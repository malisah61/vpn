package com.malisah.vpn

import android.app.Application
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel

/**
 * Uygulama süreci boyunca tek bir VPN motoru ve tünel tutulur.
 * VPN açıkken süreç yaşamaya devam ettiği için, uygulamayı kapatıp
 * açınca da bağlantı durumu doğru görünür.
 */
class VpnApp : Application() {

    lateinit var backend: GoBackend
        private set

    val tunnel = SimpleTunnel("kisisel")

    override fun onCreate() {
        super.onCreate()
        backend = GoBackend(this)
    }

    class SimpleTunnel(private val tunnelName: String) : Tunnel {
        @Volatile var state: Tunnel.State = Tunnel.State.DOWN
        var listener: ((Tunnel.State) -> Unit)? = null

        override fun getName(): String = tunnelName

        override fun onStateChange(newState: Tunnel.State) {
            state = newState
            listener?.invoke(newState)
        }
    }
}
