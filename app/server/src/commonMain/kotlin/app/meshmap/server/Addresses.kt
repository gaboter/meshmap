package app.meshmap.server

/** Адреса домашних сетей: 10.x, 172.16–31.x, 192.168.x и сам телефон. */
private val LOCAL = Regex("""^\w+://(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)""")

internal val String.isLocal: Boolean get() = LOCAL.containsMatchIn(this)

/** Wi-Fi быстрее и не тратит трафик, поэтому сначала пробуем его. */
internal fun inOrder(addresses: List<String>): List<String> = addresses.sortedByDescending { it.isLocal }

/** Адрес приходит из чужого кода и может быть каким угодно. */
internal expect fun isUsable(address: String): Boolean
