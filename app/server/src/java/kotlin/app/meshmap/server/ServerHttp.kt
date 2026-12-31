package app.meshmap.server

import app.meshmap.net.Http
import app.meshmap.net.OkHttpNet
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Обе дороги к серверу: обычная и мимо VPN. */
public class ServerHttp(client: OkHttpClient, pastVpn: PastVpn) {
    private val client = client.newBuilder()
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_SECONDS, TimeUnit.SECONDS)
        .build()

    public val usual: Http = OkHttpNet(this.client)

    public val bypass: Bypass = object : Bypass {
        override val isNeeded get() = pastVpn.vpnIsOn
        override val http = OkHttpNet(this@ServerHttp.client.newBuilder().socketFactory(pastVpn).dns(pastVpn).build())
    }

    private companion object {
        const val CONNECT_SECONDS = 5L
        const val READ_SECONDS = 30L
    }
}
