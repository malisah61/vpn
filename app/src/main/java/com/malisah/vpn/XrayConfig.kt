package com.malisah.vpn

import org.json.JSONArray
import org.json.JSONObject

/** Gizli mod için Xray çekirdek ayarını üretir. */
object XrayConfig {

    const val SOCKS_PORT = 10808

    private fun arr(vararg items: Any) = JSONArray().apply { items.forEach { put(it) } }
    private fun obj(vararg pairs: Pair<String, Any>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }

    fun build(v: Vless, bypassTurkey: Boolean): String {
        val sniffing = obj(
            "enabled" to true,
            "destOverride" to arr("http", "tls", "quic"),
            "routeOnly" to true,
        )

        val inbounds = arr(
            obj(
                "tag" to "tun",
                "protocol" to "tun",
                "settings" to obj("name" to "xray0", "MTU" to 1500, "userLevel" to 8),
                "sniffing" to sniffing,
            ),
            // Uygulamanın kendi bağlantı testi bu kapıdan geçer
            obj(
                "tag" to "socks",
                "listen" to "127.0.0.1",
                "port" to SOCKS_PORT,
                "protocol" to "socks",
                "settings" to obj("auth" to "noauth", "udp" to true, "userLevel" to 8),
                "sniffing" to sniffing,
            ),
        )

        val user = obj("id" to v.uuid, "encryption" to "none", "level" to 8)
        if (v.flow.isNotBlank()) user.put("flow", v.flow)

        val proxy = obj(
            "tag" to "proxy",
            "protocol" to "vless",
            "settings" to obj(
                "vnext" to arr(obj("address" to v.host, "port" to v.port, "users" to arr(user)))
            ),
            "streamSettings" to obj(
                "network" to "tcp",
                "security" to "reality",
                "realitySettings" to obj(
                    "serverName" to v.sni,
                    "fingerprint" to v.fp.ifBlank { "chrome" },
                    "publicKey" to v.pbk,
                    "shortId" to v.sid,
                    "spiderX" to "/",
                ),
                "sockopt" to obj("tcpFastOpen" to true),
            ),
            "mux" to obj("enabled" to false),
        )

        val outbounds = arr(
            proxy,
            obj("tag" to "direct", "protocol" to "freedom"),
            obj("tag" to "block", "protocol" to "blackhole"),
            obj("tag" to "dns-out", "protocol" to "dns"),
        )

        val rules = JSONArray()
        // Telefonun DNS sorguları Xray'in şifreli DNS'ine yönlendirilir (DNS sızıntısı yok)
        rules.put(obj("type" to "field", "inboundTag" to arr("tun"), "port" to "53", "outboundTag" to "dns-out"))
        rules.put(obj("type" to "field", "ip" to arr("geoip:private"), "outboundTag" to "direct"))
        if (bypassTurkey) {
            // Bankalar, e-Devlet ve Türk siteleri yabancı IP'yi sevmez: doğrudan bağlan
            rules.put(obj("type" to "field", "domain" to arr("domain:tr"), "outboundTag" to "direct"))
            rules.put(obj("type" to "field", "ip" to arr("geoip:tr"), "outboundTag" to "direct"))
        }

        val root = obj(
            "log" to obj("loglevel" to "warning"),
            "stats" to JSONObject(),
            "policy" to obj(
                "levels" to obj(
                    "8" to obj("handshake" to 4, "connIdle" to 300, "uplinkOnly" to 1, "downlinkOnly" to 1)
                ),
                "system" to obj("statsOutboundUplink" to true, "statsOutboundDownlink" to true),
            ),
            "dns" to obj(
                "servers" to arr("1.1.1.1", "8.8.8.8"),
                "queryStrategy" to "UseIPv4",
            ),
            "inbounds" to inbounds,
            "outbounds" to outbounds,
            "routing" to obj("domainStrategy" to "AsIs", "rules" to rules),
        )
        return root.toString()
    }
}
