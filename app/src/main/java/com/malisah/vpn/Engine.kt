package com.malisah.vpn

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Bağlantı motoru. İki yöntemi yönetir:
 *  - Hızlı mod: WireGuard (en hızlı, ama Türkiye'de bazı hatlarda engelleniyor)
 *  - Gizli mod: Xray VLESS + REALITY (trafik sıradan HTTPS gibi görünür)
 * Otomatik modda önce Hızlı denenir, sunucuya ulaşılamazsa kendiliğinden Gizli'ye geçilir.
 */
object Engine {

    enum class Status { OFF, CONNECTING, ON, ERROR }

    enum class Mode(val label: String) { AUTO("Otomatik"), FAST("Hızlı"), STEALTH("Gizli") }

    @Volatile var status = Status.OFF; private set
    @Volatile var activeMode: Mode? = null; private set
    @Volatile var message: String = ""; private set
    @Volatile var connectedAt = 0L; private set
    @Volatile var profile: Profile? = null; private set

    private lateinit var app: VpnApp
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    // Gizli mod servisinin başlama sonucunu beklemek için
    @Volatile private var xrayLatch: CountDownLatch? = null
    @Volatile private var xrayError: String? = null
    @Volatile private var cancelled = false

    // Gizli mod trafik sayaçları (Xray her sorguda sıfırlar, biz toplarız)
    @Volatile private var xrayRx = 0L
    @Volatile private var xrayTx = 0L

    fun init(a: VpnApp) { app = a }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    private fun set(s: Status, msg: String = "", mode: Mode? = activeMode) {
        status = s
        message = msg
        activeMode = if (s == Status.ON) mode else null
        main.post {
            listeners.forEach { it() }
            Notif.update(app)
        }
    }

    val isBusy get() = status == Status.CONNECTING
    val isOn get() = status == Status.ON

    // ------------------------------------------------------------ bağlan / kes

    fun connect(p: Profile, mode: Mode) {
        if (status == Status.CONNECTING || status == Status.ON) return
        cancelled = false
        profile = p
        prefs().edit().putString("sonProfil", p.id).putString("sonMod", mode.name).apply()
        set(Status.CONNECTING, "Bağlanıyor…", null)

        thread(name = "kalkan-baglan") {
            val order = when (mode) {
                Mode.FAST -> listOf(Mode.FAST)
                Mode.STEALTH -> listOf(Mode.STEALTH)
                Mode.AUTO -> listOfNotNull(
                    if (p.hasFast) Mode.FAST else null,
                    if (p.hasStealth) Mode.STEALTH else null,
                )
            }
            if (order.isEmpty() ||
                (mode == Mode.FAST && !p.hasFast) || (mode == Mode.STEALTH && !p.hasStealth)
            ) {
                set(Status.ERROR, "Bu profilde ${mode.label} mod yok. Profil türü: ${p.kinds}")
                return@thread
            }

            val errors = mutableListOf<String>()
            for (m in order) {
                if (cancelled) return@thread
                set(Status.CONNECTING, if (m == Mode.FAST) "Hızlı mod deneniyor…" else "Gizli mod deneniyor…")
                val err = try {
                    if (m == Mode.FAST) tryFast(p, strict = mode == Mode.AUTO) else tryStealth(p)
                } catch (e: Exception) {
                    e.message ?: e.javaClass.simpleName
                }
                if (cancelled) return@thread
                if (err == null) {
                    connectedAt = System.currentTimeMillis()
                    xrayRx = 0; xrayTx = 0
                    set(Status.ON, "", m)
                    return@thread
                }
                errors += "${m.label}: $err"
            }
            set(Status.ERROR, errors.joinToString("\n"))
        }
    }

    fun disconnect() {
        cancelled = true
        set(Status.CONNECTING, "Bağlantı kesiliyor…", null)
        thread(name = "kalkan-kes") {
            stopFast()
            stopStealth()
            set(Status.OFF)
        }
    }

    /** Sistem VPN iznini geri aldığında ya da Gizli mod servisi beklenmedik kapandığında. */
    fun onStealthStoppedExternally() {
        if (activeMode == Mode.STEALTH || status == Status.CONNECTING) {
            xrayLatch?.countDown()
            if (status == Status.ON) set(Status.OFF)
        }
    }

    // ------------------------------------------------------------ Hızlı mod (WireGuard)

    private fun tryFast(p: Profile, strict: Boolean): String? {
        val cfg = Config.parse(p.wg!!.byteInputStream())
        app.backend.setState(app.tunnel, Tunnel.State.UP, cfg)
        // Sunucuyla el sıkışma olana kadar bekle (en fazla 7 sn)
        val deadline = System.currentTimeMillis() + 7000
        while (System.currentTimeMillis() < deadline && !cancelled) {
            if (lastHandshake() > 0) return null
            Thread.sleep(300)
        }
        if (cancelled) return "iptal"
        return if (strict) {
            stopFast()
            "sunucuya ulaşılamadı (hat WireGuard'ı engelliyor olabilir)"
        } else {
            // Sadece Hızlı mod seçildiyse yine de açık bırak, kullanıcı görsün
            null
        }
    }

    private fun stopFast() {
        if (app.tunnel.state == Tunnel.State.UP) {
            runCatching { app.backend.setState(app.tunnel, Tunnel.State.DOWN, null) }
        }
    }

    fun lastHandshake(): Long = runCatching {
        val s = app.backend.getStatistics(app.tunnel)
        s.peers().maxOfOrNull { s.peer(it)?.latestHandshakeEpochMillis() ?: 0L } ?: 0L
    }.getOrDefault(0L)

    // ------------------------------------------------------------ Gizli mod (Xray Reality)

    private fun tryStealth(p: Profile): String? {
        xrayError = null
        val latch = CountDownLatch(1)
        xrayLatch = latch
        val i = Intent(app, XrayVpnService::class.java)
            .setAction(XrayVpnService.ACTION_START)
            .putExtra(XrayVpnService.EXTRA_PROFILE, p.id)
            .putExtra(XrayVpnService.EXTRA_BYPASS_TR, bypassTurkey())
        app.startForegroundService(i)
        if (!latch.await(20, TimeUnit.SECONDS)) {
            stopStealth()
            return "çekirdek başlatılamadı (zaman aşımı)"
        }
        xrayError?.let { stopStealth(); return it }
        if (cancelled) return "iptal"

        // Reality bağlantısı gerçekten çalışıyor mu? Sunucu üzerinden küçük bir istek at.
        val delay = runCatching { XrayVpnService.controller?.measureDelay("https://www.gstatic.com/generate_204") }
        val ms = delay.getOrNull()
        if (ms == null || ms <= 0) {
            stopStealth()
            val why = delay.exceptionOrNull()?.message?.take(120) ?: "yanıt yok"
            return "sunucuya ulaşılamadı ($why). Bulut panelinde TCP 443 açık mı?"
        }
        lastPing = ms
        return null
    }

    @Volatile var lastPing = 0L

    /** Servis çekirdeği başlattığında (hata = null) ya da başaramadığında çağırır. */
    fun onStealthStarted(error: String?) {
        xrayError = error
        xrayLatch?.countDown()
    }

    private fun stopStealth() {
        if (XrayVpnService.running) {
            app.startService(Intent(app, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_STOP))
            val deadline = System.currentTimeMillis() + 3000
            while (XrayVpnService.running && System.currentTimeMillis() < deadline) Thread.sleep(100)
        }
    }

    // ------------------------------------------------------------ istatistik

    /** (indirilen, gönderilen) bayt */
    fun traffic(): Pair<Long, Long> = when (activeMode) {
        Mode.FAST -> runCatching {
            val s = app.backend.getStatistics(app.tunnel)
            s.totalRx() to s.totalTx()
        }.getOrDefault(0L to 0L)
        Mode.STEALTH -> {
            val raw = runCatching { XrayVpnService.controller?.queryAllOutboundTrafficStats() }.getOrNull() ?: ""
            for (item in raw.split(';')) {
                val parts = item.split(',')
                if (parts.size != 3) continue
                val v = parts[2].toLongOrNull() ?: continue
                if (parts[1] == "downlink") xrayRx += v else if (parts[1] == "uplink") xrayTx += v
            }
            xrayRx to xrayTx
        }
        else -> 0L to 0L
    }

    /** Gizli modda sunucu üzerinden gecikme ölçer (ms). */
    fun measurePing(): Long? = when (activeMode) {
        Mode.STEALTH -> runCatching {
            XrayVpnService.controller?.measureDelay("https://www.gstatic.com/generate_204")
        }.getOrNull()?.also { lastPing = it }
        else -> null
    }

    // ------------------------------------------------------------ ayarlar

    fun prefs() = app.getSharedPreferences("ayarlar", Context.MODE_PRIVATE)

    fun bypassTurkey() = prefs().getBoolean("turkDisinda", true)

    fun lastMode(): Mode = runCatching { Mode.valueOf(prefs().getString("sonMod", "AUTO")!!) }.getOrDefault(Mode.AUTO)

    fun lastProfile(): Profile? = Profiles.get(app, prefs().getString("sonProfil", null))
}
