package app.meshmap.server

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal actual fun isUsable(address: String): Boolean = address.toHttpUrlOrNull() != null
