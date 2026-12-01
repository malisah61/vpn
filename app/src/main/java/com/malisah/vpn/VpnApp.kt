package com.malisah.vpn

import android.app.Application
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel

/**
 * Uygulama süreci boyunca tek bir WireGuard motoru ve bağlantı motoru tutulur.
 * VPN açıkken süreç yaşamaya devam ettiği için, uygulamayı kapatıp
 * açınca da bağlantı durumu doğru görünür.
 */
class VpnApp : Application() {

    lateinit var backend: GoBackend
        private set

    val tunnel = SimpleTunnel("kalkan")

    override fun onCreate() {
        super.onCreate()
        backend = GoBackend(this)
        Engine.init(this)
        Notif.ensureChannel(this)
    }

    class SimpleTunnel(private val tunnelName: String) : Tunnel {
        @Volatile var state: Tunnel.State = Tunnel.State.DOWN

        override fun getName(): String = tunnelName

        override fun onStateChange(newState: Tunnel.State) {
            state = newState
        }
    }
}
