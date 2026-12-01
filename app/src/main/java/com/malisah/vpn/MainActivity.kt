package com.malisah.vpn

import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.InputType
import android.view.View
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
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.File
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val app get() = application as VpnApp
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var statusText: TextView
    private lateinit var detailText: TextView
    private lateinit var connectButton: Button
    private lateinit var profileSpinner: Spinner
    private lateinit var emptyHint: TextView

    private var busy = false
    private var profiles: List<File> = emptyList()

    private val profileDir by lazy { File(filesDir, "profiller").apply { mkdirs() } }
    private val prefs by lazy { getSharedPreferences("ayarlar", MODE_PRIVATE) }

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) connect()
            else toast("VPN izni verilmedi")
        }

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
        detailText = findViewById(R.id.detailText)
        connectButton = findViewById(R.id.connectButton)
        profileSpinner = findViewById(R.id.profileSpinner)
        emptyHint = findViewById(R.id.emptyHint)

        connectButton.setOnClickListener { onConnectClicked() }
        findViewById<Button>(R.id.importFileButton).setOnClickListener {
            pickFile.launch(arrayOf("*/*"))
        }
        findViewById<Button>(R.id.pasteButton).setOnClickListener { showPasteDialog() }
        findViewById<Button>(R.id.deleteButton).setOnClickListener { deleteSelected() }
        findViewById<Button>(R.id.alwaysOnButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        }
        findViewById<Button>(R.id.helpButton).setOnClickListener { showHelp() }
        findViewById<Button>(R.id.testButton).setOnClickListener { testConnection() }

        profileSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    profiles.getOrNull(pos)?.let { prefs.edit().putString("secili", it.name).apply() }
                    render()
                }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }

        // Ayar dosyası başka bir uygulamadan "Birlikte aç" ile gönderildiyse
        intent?.data?.let { importFromUri(it) }

        loadProfiles()
    }

    override fun onStart() {
        super.onStart()
        app.tunnel.listener = { ui.post { render() } }
        render()
        ui.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        app.tunnel.listener = null
        ui.removeCallbacks(ticker)
    }

    // ---------- Bağlantı ----------

    private fun onConnectClicked() {
        if (busy) return
        if (app.tunnel.state == Tunnel.State.UP) {
            disconnect()
            return
        }
        if (selectedProfile() == null) {
            toast("Önce bir VPN ayar dosyası ekle")
            return
        }
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) vpnPermission.launch(permissionIntent) else connect()
    }

    private fun connect() {
        val file = selectedProfile() ?: return
        setBusy(true, "Bağlanıyor…")
        thread {
            try {
                val config = file.inputStream().use { Config.parse(it) }
                app.backend.setState(app.tunnel, Tunnel.State.UP, config)
                prefs.edit().putLong("baglanmaZamani", System.currentTimeMillis()).apply()
                ui.post { setBusy(false); toast("Bağlandı") }
            } catch (e: Exception) {
                ui.post {
                    setBusy(false)
                    showError("Bağlanılamadı", e)
                }
            }
        }
    }

    private fun disconnect() {
        setBusy(true, "Bağlantı kesiliyor…")
        thread {
            try {
                app.backend.setState(app.tunnel, Tunnel.State.DOWN, null)
                ui.post { setBusy(false); toast("Bağlantı kesildi") }
            } catch (e: Exception) {
                ui.post { setBusy(false); showError("Kesilemedi", e) }
            }
        }
    }

    // ---------- Profiller ----------

    private fun loadProfiles() {
        profiles = profileDir.listFiles { f -> f.name.endsWith(".conf") }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        val names = profiles.map { it.nameWithoutExtension }
        profileSpinner.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        val saved = prefs.getString("secili", null)
        val idx = profiles.indexOfFirst { it.name == saved }
        if (idx >= 0) profileSpinner.setSelection(idx)
        render()
    }

    private fun selectedProfile(): File? =
        profiles.getOrNull(profileSpinner.selectedItemPosition)

    private fun importFromUri(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                ?: throw IllegalStateException("Dosya okunamadı")
            var name = "VPN"
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val col = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (col >= 0 && c.moveToFirst()) name = c.getString(col).substringBeforeLast('.')
            }
            saveProfile(name, text)
        } catch (e: Exception) {
            showError("Dosya eklenemedi", e)
        }
    }

    private fun showPasteDialog() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val nameInput = EditText(this).apply {
            hint = "Profil adı (ör. Hollanda)"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val confInput = EditText(this).apply {
            hint = "[Interface]\nPrivateKey = …\n\n[Peer]\n…"
            minLines = 8
            gravity = android.view.Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 12f
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(nameInput)
            addView(confInput)
        }
        AlertDialog.Builder(this)
            .setTitle("Ayar metnini yapıştır")
            .setView(box)
            .setPositiveButton("Kaydet") { _, _ ->
                saveProfile(nameInput.text.toString().ifBlank { "VPN" }, confInput.text.toString())
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun saveProfile(rawName: String, text: String) {
        try {
            // Önce geçerli bir WireGuard ayarı mı diye kontrol et
            Config.parse(text.byteInputStream())
            val clean = rawName.replace(Regex("[^A-Za-z0-9ÇĞİÖŞÜçğıöşü _.-]"), "").trim()
                .ifBlank { "VPN" }.take(30)
            var file = File(profileDir, "$clean.conf")
            var n = 2
            while (file.exists()) { file = File(profileDir, "$clean ($n).conf"); n++ }
            file.writeText(text.trim() + "\n")
            prefs.edit().putString("secili", file.name).apply()
            loadProfiles()
            toast("“${file.nameWithoutExtension}” eklendi")
        } catch (e: Exception) {
            showError("Bu geçerli bir WireGuard ayarı değil", e)
        }
    }

    private fun deleteSelected() {
        val file = selectedProfile() ?: return
        AlertDialog.Builder(this)
            .setMessage("“${file.nameWithoutExtension}” silinsin mi?")
            .setPositiveButton("Sil") { _, _ ->
                file.delete()
                loadProfiles()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    // ---------- Arayüz ----------

    private fun setBusy(value: Boolean, message: String? = null) {
        busy = value
        if (message != null) statusText.text = message
        render()
    }

    private fun render() {
        val up = app.tunnel.state == Tunnel.State.UP
        val hasProfiles = profiles.isNotEmpty()
        emptyHint.visibility = if (hasProfiles) View.GONE else View.VISIBLE
        profileSpinner.isEnabled = !up && !busy
        connectButton.isEnabled = !busy
        connectButton.text = if (up) "KES" else "BAĞLAN"
        connectButton.setBackgroundResource(if (up) R.drawable.btn_on else R.drawable.btn_off)
        if (!busy) {
            statusText.text = if (up) "🔒 Bağlı" else "🔓 Bağlı değil"
            statusText.setTextColor(getColor(if (up) R.color.green else R.color.grey))
        }
        if (!up) detailText.text = selectedProfile()?.let { "Profil: ${it.nameWithoutExtension}\nSunucu: ${serverOf(it)}" } ?: ""
    }

    private fun refreshStats() {
        if (app.tunnel.state != Tunnel.State.UP) return
        thread {
            val line = try {
                val s = app.backend.getStatistics(app.tunnel)
                var lastHs = 0L
                for (key in s.peers()) {
                    val p = s.peer(key) ?: continue
                    if (p.latestHandshakeEpochMillis() > lastHs) lastHs = p.latestHandshakeEpochMillis()
                }
                val hs = if (lastHs <= 0L) "❌ Sunucuyla el sıkışma YOK"
                else "✅ Son el sıkışma: ${(System.currentTimeMillis() - lastHs) / 1000} sn önce"
                "↓ ${human(s.totalRx())}   ↑ ${human(s.totalTx())}\n$hs"
            } catch (e: Exception) { "İstatistik okunamadı: ${e.message}" }
            val since = prefs.getLong("baglanmaZamani", 0L)
            val secs = if (since > 0) (System.currentTimeMillis() - since) / 1000 else 0
            val dur = String.format("%02d:%02d:%02d", secs / 3600, secs / 60 % 60, secs % 60)
            val name = selectedProfile()?.nameWithoutExtension ?: ""
            ui.post { detailText.text = "Profil: $name\nSüre: $dur\n$line" }
        }
    }

    /** İnternette görünen IP adresini ve ülkeyi gösterir. Türkiye çıkıyorsa VPN çalışmıyordur. */
    private fun testConnection() {
        toast("Test ediliyor…")
        thread {
            val msg = try {
                val conn = java.net.URL("https://ipwho.is/").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                val body = conn.inputStream.use { it.readBytes().decodeToString() }
                val j = org.json.JSONObject(body)
                val country = j.optString("country", "?")
                val ip = j.optString("ip", "?")
                val isp = j.optJSONObject("connection")?.optString("isp", "") ?: ""
                val verdict = if (j.optString("country_code") == "TR")
                    "⚠️ Türkiye görünüyor: trafik VPN'den GEÇMİYOR."
                else "✅ VPN çalışıyor, trafik yurt dışından çıkıyor."
                "$verdict\n\nIP: $ip\nÜlke: $country\nŞirket: $isp"
            } catch (e: Exception) {
                if (app.tunnel.state == Tunnel.State.UP)
                    "❌ İnternete hiç çıkılamadı. VPN açık ama sunucuya ulaşılamıyor.\n\n" +
                        "Başka bir sunucunun dosyasını dene ya da Wi-Fi / mobil veri arasında geçiş yap.\n\n(${e.message})"
                else "❌ İnternete çıkılamadı: ${e.message}"
            }
            ui.post {
                AlertDialog.Builder(this).setTitle("Bağlantı testi").setMessage(msg)
                    .setPositiveButton("Tamam", null).show()
            }
        }
    }

    private fun serverOf(file: File): String = try {
        val cfg = file.inputStream().use { Config.parse(it) }
        cfg.peers.firstOrNull()?.endpoint?.orElse(null)?.host ?: "?"
    } catch (e: Exception) { "?" }

    private fun human(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }

    private fun showHelp() {
        AlertDialog.Builder(this)
            .setTitle("Nasıl kullanılır?")
            .setMessage(
                "1) Bir WireGuard ayar dosyası (.conf) edin. Ücretsiz yol: proton.me/vpn üzerinden " +
                    "ücretsiz hesap aç → account.protonvpn.com → Downloads → WireGuard configuration " +
                    "→ Android, ücretsiz bir sunucu seç ve dosyayı indir.\n\n" +
                    "2) Burada “Dosyadan ekle” ile o dosyayı seç.\n\n" +
                    "3) BAĞLAN'a bas, ilk seferde Android izin soracak, Tamam de.\n\n" +
                    "İpucu: “Her zaman açık VPN” ayarından bu uygulamayı seçersen telefon açılınca " +
                    "otomatik bağlanır."
            )
            .setPositiveButton("Tamam", null)
            .show()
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
