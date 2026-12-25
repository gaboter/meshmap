package app.meshmap.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

/** Торопит [link], когда у телефона появляется сеть, и следит для [pastVpn], какие сети есть кроме VPN. */
public fun watchNetwork(context: Context, link: ServerLink, pastVpn: PastVpn) {
    val networks = context.getSystemService(ConnectivityManager::class.java)
    networks.registerDefaultNetworkCallback(
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = link.hurry()

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                pastVpn.vpnIsOn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        },
    )
    // Запрос сам требует сеть без VPN. Интернета в ней может и не быть: компьютеру в той же сети Wi-Fi он не нужен.
    networks.registerNetworkCallback(
        NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR).build(),
        PlainNetworks(pastVpn, link),
    )
}

/** Из сетей без VPN выбирает Wi-Fi, а если его нет, мобильную. */
private class PlainNetworks(private val pastVpn: PastVpn, private val link: ServerLink) : ConnectivityManager.NetworkCallback() {
    private val isWifi = mutableMapOf<Network, Boolean>()

    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
        val isNew = network !in isWifi
        isWifi[network] = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        if (isNew) choose()
    }

    override fun onLost(network: Network) {
        isWifi -= network
        choose()
    }

    private fun choose() {
        val best = isWifi.entries.sortedByDescending { it.value }.firstOrNull()?.key
        pastVpn.network = best?.let { PlainNetwork(it.socketFactory) { host -> it.getAllByName(host).toList() } }
        if (best != null) link.hurry()
    }
}
