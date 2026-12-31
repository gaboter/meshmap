package app.meshmap.net

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.IOException
import java.util.concurrent.TimeUnit

public class OkHttpNet(private val client: OkHttpClient) : Http {

    override suspend fun <T> send(request: HttpRequest, read: (HttpAnswer) -> T): T = withContext(Dispatchers.IO) {
        coroutineScope {
            val call = client.newCall(request.toOkHttp())
            request.timeoutMs?.let { call.timeout().timeout(it, TimeUnit.MILLISECONDS) }
            // Чтение из сети само об отмене не узнает.
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            call.execute().use { read(Answer(it)) }.also { guard.cancel() }
        }
    }

    override fun openSocket(url: String, listener: SocketListener): Socket =
        OpenSocket(client.newWebSocket(Request.Builder().url(url).build(), Listener(listener)))

    private fun HttpRequest.toOkHttp() = Request.Builder().url(url)
        .apply { headers.forEach(::header) }
        .apply { body?.let { post(it.toRequestBody()) } }
        .build()

    private class Answer(private val response: Response) :
        HttpAnswer(response.code, response.body?.source() ?: throw IOException("Пустой ответ")) {
        override fun header(name: String): String? = response.header(name)
    }

    private class OpenSocket(private val socket: WebSocket) : Socket {
        override fun send(text: String) = socket.send(text)
        override fun send(bytes: ByteArray) = socket.send(bytes.toByteString())
        override fun close() = socket.close(NORMAL_CLOSE, null)
        override fun cancel() = socket.cancel()
    }

    private class Listener(private val listener: SocketListener) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
        override fun onMessage(webSocket: WebSocket, text: String) = listener.onText(text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = listener.onBytes(bytes.toByteArray())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = listener.onClosed("закрыто, код $code")
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            listener.onClosed(response?.let { "ответ ${it.code}" } ?: t::class.simpleName.orEmpty())
    }

    private companion object {
        const val NORMAL_CLOSE = 1000
    }
}
