package app.meshmap.server

import okhttp3.Dns
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

/** Сеть телефона без VPN: как в ней соединяться и узнавать адреса. */
public class PlainNetwork(internal val sockets: SocketFactory, internal val dns: (String) -> List<InetAddress>)

/**
 * Дорога к серверу мимо VPN. Он забирает себе и домашние адреса, а иногда не пускает и к серверу в интернете.
 */
public class PastVpn : SocketFactory(), Dns {

    /** Нынешний Wi-Fi или мобильный интернет. */
    @Volatile public var network: PlainNetwork? = null

    @Volatile public var vpnIsOn: Boolean = false

    /** OkHttp зовёт только эту функцию. Если VPN запрещает ходить мимо себя, остаётся обычный путь. */
    override fun createSocket(): Socket = try {
        network?.sockets?.createSocket()
    } catch (_: IOException) {
        null
    } ?: Socket()

    override fun lookup(hostname: String): List<InetAddress> = network?.dns?.invoke(hostname) ?: Dns.SYSTEM.lookup(hostname)

    override fun createSocket(host: String, port: Int): Socket = getDefault().createSocket(host, port)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        getDefault().createSocket(host, port, localHost, localPort)

    override fun createSocket(host: InetAddress, port: Int): Socket = getDefault().createSocket(host, port)

    override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int): Socket =
        getDefault().createSocket(host, port, localHost, localPort)
}
