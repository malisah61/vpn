package com.malisah.vpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Gizli mod ayarını üretir ve build/ klasörüne yazar.
 * CI, bu dosyaları gerçek Xray programıyla (`xray run -test`) doğrular.
 */
class XrayConfigTest {

    private val v = Vless(
        host = "203.0.113.10",
        port = 443,
        uuid = "b831381d-6324-4d53-ad4f-8cda48b30811",
        flow = "xtls-rprx-vision",
        sni = "www.microsoft.com",
        pbk = "Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw",
        sid = "6ba85179e30d4fc2",
    )

    @Test
    fun ayarlarUretilirVeKaydedilir() {
        val out = File("build/xray-test").apply { mkdirs() }
        for (bypass in listOf(true, false)) {
            val json = XrayConfig.build(v, bypass)
            val o = JSONObject(json)
            assertEquals("vless", o.getJSONArray("outbounds").getJSONObject(0).getString("protocol"))
            assertTrue(json.contains("\"reality\""))
            File(out, "istemci-$bypass.json").writeText(json)
        }
    }
}
