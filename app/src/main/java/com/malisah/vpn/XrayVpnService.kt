package com.malisah.vpn

import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File
import kotlin.concurrent.thread

/**
 * Gizli mod: Xray VLESS + REALITY.
 * Telefonun bütün trafiği TUN arayüzünden Xray çekirdeğine, oradan da
 * sıradan bir HTTPS bağlantısı gibi görünen şifreli tünelle sunucuya gider.
 */
class XrayVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.malisah.vpn.START"
        const val ACTION_STOP = "com.malisah.vpn.STOP"
        const val EXTRA_PROFILE = "profil"
        const val EXTRA_BYPASS_TR = "turkDisinda"
        private const val TAG = "KalkanXray"

        @Volatile var running = false; private set
        @Volatile var controller: CoreController? = null; private set
        @Volatile private var envReady = false
    }

    private var tun: ParcelFileDescriptor? = null
    private var stopRequested = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested = true
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                stopRequested = false
                goForeground()
                val id = intent.getStringExtra(EXTRA_PROFILE)
                val bypass = intent.getBooleanExtra(EXTRA_BYPASS_TR, true)
                thread(name = "kalkan-xray") { start(id, bypass) }
            }
            else -> {
                // "Her zaman açık VPN" sistem tarafından başlattı: son kullanılan profil ve modla bağlan
                goForeground()
                stopForegroundCompat()
                stopSelf()
                val p = Engine.lastProfile()
                if (p != null && !Engine.isOn && !Engine.isBusy) Engine.connect(p, Engine.lastMode())
            }
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val n = Notif.build(this, "Gizli mod başlatılıyor…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notif.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notif.ID, n)
        }
    }

    private fun start(profileId: String?, bypassTurkey: Boolean) {
        try {
            val p = Profiles.get(this, profileId) ?: throw IllegalStateException("Profil bulunamadı")
            val v = p.vless ?: throw IllegalStateException("Bu profilde Gizli mod yok")

            prepareEnv()

            val builder = Builder()
                .setSession("Kalkan VPN – ${p.name}")
                .setMtu(1500)
                .addAddress("10.10.14.1", 30)
                .addRoute("0.0.0.0", 0)
                // IPv6 sızıntısını önlemek için IPv6 da tünele alınır
                .addAddress("fd66:6b61:6c6b::1", 126)
                .addRoute("::", 0)
                .addDnsServer("1.1.1.1")
                // Xray'in kendi bağlantıları tünelin dışından gitmeli, yoksa döngü olur
                .addDisallowedApplication(packageName)
            if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

            val iface = builder.establish() ?: throw IllegalStateException("VPN izni yok")
            tun = iface

            val c = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup(): Long = 0
                override fun shutdown(): Long = 0
                override fun onEmitStatus(code: Long, msg: String?): Long {
                    Log.i(TAG, "durum $code: $msg")
                    return 0
                }
            })
            c.startLoop(XrayConfig.build(v, bypassTurkey), iface.fd)
            controller = c
            running = true
            Notif.update(this)
            Engine.onStealthStarted(null)
        } catch (e: Throwable) {
            Log.e(TAG, "başlatılamadı", e)
            Engine.onStealthStarted(e.message ?: e.javaClass.simpleName)
            shutdown()
        }
    }

    /** Xray'in ülke/IP veritabanını (geoip.dat) uygulama klasörüne bir kez kopyalar. */
    private fun prepareEnv() {
        if (envReady) return
        val dir = File(filesDir, "xray").apply { mkdirs() }
        for (name in listOf("geoip.dat")) {
            val out = File(dir, name)
            val size = runCatching { assets.openFd(name).length }.getOrDefault(-1L)
            if (!out.exists() || out.length() == 0L || (size > 0 && out.length() != size)) {
                val tmp = File(dir, "$name.tmp")
                assets.open(name).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.renameTo(out)
            }
        }
        Libv2ray.initCoreEnv(dir.absolutePath, "")
        envReady = true
    }

    @Synchronized
    private fun shutdown() {
        runCatching { controller?.stopLoop() }
        controller = null
        runCatching { tun?.close() }
        tun = null
        val wasRunning = running
        running = false
        stopForegroundCompat()
        stopSelf()
        if (wasRunning && !stopRequested) Engine.onStealthStoppedExternally()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }

    /** Kullanıcı başka bir VPN açtı ya da sistemden izni geri aldı. */
    override fun onRevoke() {
        shutdown()
        Engine.onStealthStoppedExternally()
    }

    override fun onDestroy() {
        if (running) shutdown()
        super.onDestroy()
    }
}
