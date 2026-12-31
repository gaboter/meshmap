package app.meshmap.server

import platform.Foundation.NSURL

internal actual fun isUsable(address: String): Boolean {
    val url = NSURL.URLWithString(address) ?: return false
    return url.scheme?.lowercase() in listOf("http", "https") && !url.host.isNullOrEmpty()
}
