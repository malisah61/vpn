package com.malisah.vpn

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val ui = Handler(Looper.getMainLooper())

    private lateinit var statusText: TextView
    private lateinit var messageText: TextView
    private lateinit var detailText: TextView
    private lateinit var connectButton: Button
    private lateinit var profileSpinner: Spinner
    private lateinit var profileInfo: TextView
    private lateinit var emptyHint: TextView
    private lateinit var modeHint: TextView
    private lateinit var bypassSwitch: SwitchCompat
    private lateinit var modeButtons: Map<Engine.Mode, Button>

    private var profiles: List<Profile> = emptyList()
    private var mode = Engine.Mode.AUTO
    private var tick = 0

    private val listener: () -> Unit = { render() }

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) doConnect() else toast("VPN izni verilmedi")
        }

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val pickFile =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFromUri(uri)
        }

    private val ticker = object : Runnable {
        override fun run() {
            refreshStats()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        messageText = findViewById(R.id.messageText)
        detailText = findViewById(R.id.detailText)
        connectButton = findViewById(R.id.connectButton)
        profileSpinner = findViewById(R.id.profileSpinner)
        profileInfo = findViewById(R.id.profileInfo)
        emptyHint = findViewById(R.id.emptyHint)
        modeHint = findViewById(R.id.modeHint)
        bypassSwitch = findViewById(R.id.bypassSwitch)
        modeButtons = mapOf(
            Engine.Mode.AUTO to findViewById(R.id.modeAuto),
            Engine.Mode.FAST to findViewById(R.id.modeFast),
            Engine.Mode.STEALTH to findViewById(R.id.modeStealth),
        )

        mode = Engine.lastMode()
        modeButtons.forEach { (m, b) ->
            b.setOnClickListener {
                mode = m
                Engine.prefs().edit().putString("sonMod", m.name).apply()
                render()
            }
        }

        bypassSwitch.isChecked = Engine.bypassTurkey()
        bypassSwitch.setOnCheckedChangeListener { _, checked ->
            Engine.prefs().edit().putBoolean("turkDisinda", checked).apply()
            if (Engine.isOn && Engine.activeMode == Engine.Mode.STEALTH) {
                toast("Değişiklik bir sonraki bağlantıda geçerli olur")
            }
        }

        connectButton.setOnClickListener { onConnectClicked() }
        findViewById<Button>(R.id.pasteButton).setOnClickListener { showPasteDialog() }
        findViewById<Button>(R.id.importFileButton).setOnClickListener { pickFile.launch(arrayOf("*/*")) }
        findViewById<Button>(R.id.deleteButton).setOnClickListener { deleteSelected() }
        findViewById<Button>(R.id.alwaysOnButton).setOnClickListener { showAlwaysOnHelp() }
        findViewById<Button>(R.id.helpButton).setOnClickListener {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/malisah61/vpn/blob/main/SUNUCU.md")))
        }
        findViewById<Button>(R.id.testButton).setOnClickListener { testConnection() }
        findViewById<TextView>(R.id.versionText).text = runCatching {
            "Sürüm " + packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("")

        profileSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                profiles.getOrNull(pos)?.let { Engine.prefs().edit().putString("sonProfil", it.id).apply() }
                render()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        // Başka bir uygulamadan "Birlikte aç" ile .conf dosyası ya da link geldiyse
        handleIncoming(intent)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        loadProfiles()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(i: Intent?) {
        val data = i?.data ?: return
        if (data.scheme == "kalkan" || data.scheme == "vless") addProfileFromText(data.toString(), "VPN")
        else importFromUri(data)
    }

    override fun onStart() {
        super.onStart()
        Engine.addListener(listener)
        render()
        ui.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        Engine.removeListener(listener)
        ui.removeCallbacks(ticker)
    }

    // ------------------------------------------------------------ bağlantı

    private fun onConnectClicked() {
        when {
            Engine.isBusy -> { Engine.disconnect(); return }
            Engine.isOn -> { Engine.disconnect(); return }
        }
        if (selectedProfile() == null) {
            toast("Önce bir sunucu profili ekle")
            return
        }
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) vpnPermission.launch(permissionIntent) else doConnect()
    }

    private fun doConnect() {
        val p = selectedProfile() ?: return
        Engine.connect(p, mode)
    }

    // ------------------------------------------------------------ profiller

    private fun loadProfiles() {
        profiles = Profiles.list(this)
        profileSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, profiles.map { it.name }
        )
        val saved = Engine.prefs().getString("sonProfil", null)
        val idx = profiles.indexOfFirst { it.id == saved }
        if (idx >= 0) profileSpinner.setSelection(idx)
        render()
    }

    private fun selectedProfile(): Profile? = profiles.getOrNull(profileSpinner.selectedItemPosition)

    private fun importFromUri(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                ?: throw IllegalStateException("Dosya okunamadı")
            var name = "VPN"
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val col = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (col >= 0 && c.moveToFirst()) name = c.getString(col).substringBeforeLast('.')
            }
            addProfileFromText(text, name)
        } catch (e: Exception) {
            showError("Dosya eklenemedi", e)
        }
    }

    private fun showPasteDialog() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
            .primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val looksValid = clip.trim().let { it.startsWith("kalkan://") || it.startsWith("vless://") || it.contains("[Interface]") }

        val nameInput = EditText(this).apply {
            hint = "Profil adı (isteğe bağlı)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val textInput = EditText(this).apply {
            hint = "kalkan://…  ya da  vless://…  ya da  [Interface]…"
            minLines = 5
            gravity = android.view.Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 12f
            if (looksValid) setText(clip.trim())
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(nameInput)
            addView(textInput)
        }
        AlertDialog.Builder(this)
            .setTitle(if (looksValid) "Panodaki link bulundu" else "Bağlantı linkini yapıştır")
            .setView(box)
            .setPositiveButton("Ekle") { _, _ ->
                addProfileFromText(textInput.text.toString(), nameInput.text.toString().ifBlank { "VPN" }, nameInput.text.isNotBlank())
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun addProfileFromText(text: String, name: String, forceName: Boolean = false) {
        try {
            var p = Profiles.parse(text, name)
            if (forceName) p = p.copy(name = name)
            Profiles.save(this, p)
            Engine.prefs().edit().putString("sonProfil", p.id).apply()
            loadProfiles()
            AlertDialog.Builder(this)
                .setTitle("✅ Profil eklendi")
                .setMessage("${p.name}\nSunucu: ${p.server}\nModlar: ${p.kinds}")
                .setPositiveButton("Tamam", null)
                .show()
        } catch (e: Exception) {
            showError("Eklenemedi", e)
        }
    }

    private fun deleteSelected() {
        val p = selectedProfile() ?: return
        if (Engine.isOn && Engine.profile?.id == p.id) {
            toast("Önce bağlantıyı kes")
            return
        }
        AlertDialog.Builder(this)
            .setMessage("“${p.name}” silinsin mi?")
            .setPositiveButton("Sil") { _, _ ->
                Profiles.delete(this, p.id)
                loadProfiles()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    // ------------------------------------------------------------ arayüz

    private fun render() {
        if (!::statusText.isInitialized) return
        val st = Engine.status
        val p = selectedProfile()

        emptyHint.visibility = if (profiles.isEmpty()) View.VISIBLE else View.GONE
        profileInfo.text = p?.let { "Sunucu: ${it.server}  ·  Modlar: ${it.kinds}" } ?: ""
        val locked = st == Engine.Status.ON || st == Engine.Status.CONNECTING
        profileSpinner.isEnabled = !locked

        // mod düğmeleri
        modeButtons.forEach { (m, b) ->
            val available = p == null || when (m) {
                Engine.Mode.AUTO -> true
                Engine.Mode.FAST -> p.hasFast
                Engine.Mode.STEALTH -> p.hasStealth
            }
            b.isEnabled = !locked && available
            b.alpha = if (available) 1f else 0.35f
            b.setBackgroundResource(if (m == mode) R.drawable.mode_selected else android.R.color.transparent)
            b.setTextColor(getColor(if (m == mode) R.color.white else R.color.grey))
        }
        modeHint.text = when (mode) {
            Engine.Mode.AUTO -> "Önce en hızlı yöntemi dener, hat engelliyorsa kendiliğinden Gizli moda geçer."
            Engine.Mode.FAST -> "WireGuard: en hızlısı. Bazı hatlarda engellenebilir."
            Engine.Mode.STEALTH -> "Reality: trafik sıradan bir web sitesine giriş gibi görünür. Engellere karşı en güçlüsü."
        }

        when (st) {
            Engine.Status.ON -> {
                statusText.text = "🔒 Bağlı · ${Engine.activeMode?.label} mod"
                statusText.setTextColor(getColor(R.color.green))
                messageText.text = Engine.profile?.name ?: ""
                connectButton.text = "KES"
                connectButton.setBackgroundResource(R.drawable.btn_on)
            }
            Engine.Status.CONNECTING -> {
                statusText.text = "⏳ Bekleyin"
                statusText.setTextColor(getColor(R.color.amber))
                messageText.text = Engine.message
                connectButton.text = "İPTAL"
                connectButton.setBackgroundResource(R.drawable.btn_busy)
                detailText.text = ""
            }
            Engine.Status.ERROR -> {
                statusText.text = "⚠️ Bağlanılamadı"
                statusText.setTextColor(getColor(R.color.amber))
                messageText.text = Engine.message
                connectButton.text = "BAĞLAN"
                connectButton.setBackgroundResource(R.drawable.btn_off)
                detailText.text = ""
            }
            Engine.Status.OFF -> {
                statusText.text = "🔓 Bağlı değil"
                statusText.setTextColor(getColor(R.color.grey))
                messageText.text = ""
                connectButton.text = "BAĞLAN"
                connectButton.setBackgroundResource(R.drawable.btn_off)
                detailText.text = ""
            }
        }
    }

    private fun refreshStats() {
        if (!Engine.isOn) return
        tick++
        thread {
            val (rx, tx) = Engine.traffic()
            val secs = (System.currentTimeMillis() - Engine.connectedAt) / 1000
            val dur = String.format("%02d:%02d:%02d", secs / 3600, secs / 60 % 60, secs % 60)
            val extra = when (Engine.activeMode) {
                Engine.Mode.FAST -> {
                    val hs = Engine.lastHandshake()
                    if (hs <= 0) "❌ Sunucuyla el sıkışma yok"
                    else "✅ Son el sıkışma: ${(System.currentTimeMillis() - hs) / 1000} sn önce"
                }
                Engine.Mode.STEALTH -> {
                    if (tick % 15 == 1) Engine.measurePing()
                    if (Engine.lastPing > 0) "📶 Gecikme: ${Engine.lastPing} ms" else "📶 Gecikme ölçülüyor…"
                }
                else -> ""
            }
            ui.post {
                if (Engine.isOn) detailText.text = "Süre: $dur\n↓ ${human(rx)}   ↑ ${human(tx)}\n$extra"
            }
        }
    }

    // ------------------------------------------------------------ test

    /** İnternette görünen IP adresini ve ülkeyi gösterir. Türkiye çıkıyorsa VPN çalışmıyordur. */
    private fun testConnection() {
        toast("Test ediliyor…")
        val stealth = Engine.isOn && Engine.activeMode == Engine.Mode.STEALTH
        thread {
            val msg = try {
                val url = URL("https://ipwho.is/")
                // Uygulamanın kendisi Gizli modda tünel dışında kalır; testi tünelden geçirmek için yerel kapıyı kullan
                val conn = (if (stealth) url.openConnection(
                    Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", XrayConfig.SOCKS_PORT))
                ) else url.openConnection()) as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                val t0 = System.currentTimeMillis()
                val body = conn.inputStream.use { it.readBytes().decodeToString() }
                val ms = System.currentTimeMillis() - t0
                val j = org.json.JSONObject(body)
                val verdict = when {
                    !Engine.isOn -> "ℹ️ VPN kapalı, normal bağlantın:"
                    j.optString("country_code") == "TR" -> "⚠️ Türkiye görünüyor: trafik VPN'den GEÇMİYOR."
                    else -> "✅ VPN çalışıyor, trafik yurt dışından çıkıyor."
                }
                val isp = j.optJSONObject("connection")?.optString("isp", "") ?: ""
                "$verdict\n\nIP: ${j.optString("ip")}\nÜlke: ${j.optString("country")} ${j.optJSONObject("flag")?.optString("emoji") ?: ""}\nŞirket: $isp\nYanıt süresi: $ms ms"
            } catch (e: Exception) {
                if (Engine.isOn) "❌ İnternete çıkılamadı. VPN açık ama sunucuya ulaşılamıyor.\n\n(${e.message})"
                else "❌ İnternete çıkılamadı: ${e.message}"
            }
            ui.post {
                AlertDialog.Builder(this).setTitle("Bağlantı testi").setMessage(msg)
                    .setPositiveButton("Tamam", null).show()
            }
        }
    }

    // ------------------------------------------------------------ yardımcılar

    private fun showAlwaysOnHelp() {
        AlertDialog.Builder(this)
            .setTitle("Her zaman açık VPN")
            .setMessage(
                "Açılacak ekranda Kalkan VPN'in yanındaki ⚙️ simgesine bas:\n\n" +
                    "• “Her zaman açık VPN” → telefon açılınca kendiliğinden bağlanır.\n" +
                    "• “VPN olmadan bağlantıları engelle” → VPN düşerse internet de kesilir, " +
                    "gerçek IP'n asla açığa çıkmaz (kill switch)."
            )
            .setPositiveButton("Ayarları aç") { _, _ -> startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun human(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }

    private fun showError(title: String, e: Exception) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(e.message ?: e.javaClass.simpleName)
            .setPositiveButton("Tamam", null)
            .show()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
