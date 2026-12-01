package com.malisah.vpn

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.wireguard.config.Config
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Gizli mod (Xray VLESS + REALITY) bağlantı bilgileri. */
data class Vless(
    val host: String,
    val port: Int,
    val uuid: String,
    val flow: String,
    val sni: String,
    val pbk: String,
    val sid: String,
    val fp: String = "chrome",
) {
    fun toJson() = JSONObject()
        .put("host", host).put("port", port).put("uuid", uuid).put("flow", flow)
        .put("sni", sni).put("pbk", pbk).put("sid", sid).put("fp", fp)

    companion object {
        fun fromJson(o: JSONObject) = Vless(
            o.getString("host"), o.getInt("port"), o.getString("uuid"),
            o.optString("flow", ""), o.getString("sni"), o.getString("pbk"),
            o.optString("sid", ""), o.optString("fp", "chrome"),
        )
    }
}

/**
 * Bir sunucu profili. Kendi sunucumuzdan gelen profil iki modu birden içerir:
 *  - wg: Hızlı mod (WireGuard ayar metni)
 *  - vless: Gizli mod (Reality)
 */
data class Profile(
    val id: String,
    val name: String,
    val wg: String?,
    val vless: Vless?,
) {
    val hasFast get() = wg != null
    val hasStealth get() = vless != null

    val kinds: String
        get() = listOfNotNull(if (hasFast) "Hızlı" else null, if (hasStealth) "Gizli" else null)
            .joinToString(" + ")

    val server: String
        get() = vless?.host ?: runCatching {
            Config.parse(wg!!.byteInputStream()).peers.firstOrNull()?.endpoint?.orElse(null)?.host
        }.getOrNull() ?: "?"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).apply {
        wg?.let { put("wg", it) }
        vless?.let { put("vless", it.toJson()) }
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            o.getString("id"),
            o.getString("name"),
            if (o.has("wg")) o.getString("wg") else null,
            o.optJSONObject("vless")?.let { Vless.fromJson(it) },
        )
    }
}

object Profiles {

    private fun dir(ctx: Context) = File(ctx.filesDir, "profiller2").apply { mkdirs() }

    fun list(ctx: Context): List<Profile> {
        migrateOld(ctx)
        return dir(ctx).listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { runCatching { Profile.fromJson(JSONObject(it.readText())) }.getOrNull() }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    fun get(ctx: Context, id: String?): Profile? = id?.let { list(ctx).firstOrNull { p -> p.id == it } }

    fun save(ctx: Context, p: Profile) = File(dir(ctx), "${p.id}.json").writeText(p.toJson().toString())

    fun delete(ctx: Context, id: String) { File(dir(ctx), "$id.json").delete() }

    /** İlk sürümde .conf olarak kaydedilen profilleri yeni biçime taşır. */
    private fun migrateOld(ctx: Context) {
        val old = File(ctx.filesDir, "profiller")
        val files = old.listFiles { f -> f.name.endsWith(".conf") } ?: return
        for (f in files) {
            runCatching {
                save(ctx, Profile(newId(), f.nameWithoutExtension, f.readText(), null))
                f.delete()
            }
        }
    }

    fun newId(): String = UUID.randomUUID().toString().take(8)

    /**
     * Desteklenen biçimler:
     *  - kalkan://...  (kendi sunucumuzun kurulum betiğinin verdiği link: iki mod birden)
     *  - vless://...   (Reality linki: sadece Gizli mod)
     *  - [Interface]…  (WireGuard .conf metni: sadece Hızlı mod)
     */
    fun parse(text: String, fallbackName: String = "VPN"): Profile {
        val t = text.trim()
        return when {
            t.startsWith("kalkan://", ignoreCase = true) -> parseKalkan(t)
            t.startsWith("vless://", ignoreCase = true) -> parseVless(t, fallbackName)
            t.contains("[Interface]") -> {
                Config.parse(t.byteInputStream()) // geçerli mi?
                Profile(newId(), fallbackName, t + "\n", null)
            }
            else -> throw IllegalArgumentException(
                "Tanınmayan biçim. kalkan:// linki, vless:// linki ya da WireGuard ayarı olmalı."
            )
        }
    }

    private fun parseKalkan(link: String): Profile {
        val b64 = link.substringAfter("://").trim().replace("\\s".toRegex(), "")
        val json = String(Base64.decode(b64, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        val o = JSONObject(json)
        val host = o.getString("s")
        val v = o.optJSONObject("v")?.let {
            Vless(
                host = host,
                port = it.optInt("p", 443),
                uuid = it.getString("u"),
                flow = it.optString("f", "xtls-rprx-vision"),
                sni = it.getString("sni"),
                pbk = it.getString("k"),
                sid = it.optString("i", ""),
            )
        }
        val wg = if (o.has("w")) o.getString("w").also { Config.parse(it.byteInputStream()) } + "\n" else null
        if (v == null && wg == null) throw IllegalArgumentException("Link boş görünüyor")
        return Profile(newId(), o.optString("n", "Kalkan"), wg, v)
    }

    private fun parseVless(link: String, fallbackName: String): Profile {
        val u = Uri.parse(link)
        val security = u.getQueryParameter("security") ?: ""
        if (security != "reality") throw IllegalArgumentException("Sadece Reality (security=reality) linkleri destekleniyor")
        val type = u.getQueryParameter("type") ?: "tcp"
        if (type != "tcp") throw IllegalArgumentException("Sadece TCP aktarımlı Reality destekleniyor")
        val v = Vless(
            host = u.host ?: throw IllegalArgumentException("Sunucu adresi yok"),
            port = if (u.port > 0) u.port else 443,
            uuid = u.userInfo ?: throw IllegalArgumentException("Kullanıcı kimliği yok"),
            flow = u.getQueryParameter("flow") ?: "",
            sni = u.getQueryParameter("sni") ?: throw IllegalArgumentException("sni yok"),
            pbk = u.getQueryParameter("pbk") ?: throw IllegalArgumentException("pbk (açık anahtar) yok"),
            sid = u.getQueryParameter("sid") ?: "",
            fp = u.getQueryParameter("fp") ?: "chrome",
        )
        val name = u.fragment?.takeIf { it.isNotBlank() } ?: fallbackName
        return Profile(newId(), name, null, v)
    }
}
