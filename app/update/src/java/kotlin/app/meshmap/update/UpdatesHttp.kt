package app.meshmap.update

import app.meshmap.net.Http
import app.meshmap.net.OkHttpNet
import okhttp3.OkHttpClient

/** На адрес без шифрования не переходим, даже если туда отправит сам сервер. */
public fun updatesHttp(client: OkHttpClient): Http = OkHttpNet(client.newBuilder().followSslRedirects(false).build())
