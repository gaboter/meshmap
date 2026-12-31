package app.meshmap.net

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDelegateProtocol
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue

/**
 * Сеть iPhone. Нужна одна на всё приложение: у каждой свои соединения.
 *
 * Отдельного срока на само соединение у системы нет, поэтому недоступный адрес молчит до [SILENCE_SECONDS].
 */
public class AppleNet : Http {
    private val exchanges = Exchanges()
    private val requests = session(exchanges, SILENCE_SECONDS, eventQueue())

    private val socketEvents = eventQueue()
    private val openSockets = OpenSockets()
    private val sockets = session(openSockets, SOCKET_SILENCE_SECONDS, socketEvents)

    override suspend fun <T> send(request: HttpRequest, read: (HttpAnswer) -> T): T = withContext(Dispatchers.IO) {
        coroutineScope {
            val exchange = exchanges.start(requests.dataTaskWithRequest(request.toApple()))
            // Чтение из сети само об отмене не узнает.
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    delay(request.timeoutMs ?: Long.MAX_VALUE)
                } finally {
                    exchange.stop()
                }
            }
            read(exchange.answer()).also { guard.cancel() }
        }
    }

    override fun openSocket(url: String, listener: SocketListener): Socket {
        val task = sockets.webSocketTaskWithURL(parse(webSocketUrl(url)))
        task.maximumMessageSize = LONGEST_MESSAGE
        return AppleSocket(task, listener, socketEvents).also(openSockets::start)
    }

    private fun HttpRequest.toApple() = NSMutableURLRequest(parse(url)).also { request ->
        body?.let {
            request.setHTTPMethod("POST")
            request.setHTTPBody(it.toNSData())
            // Иначе система назовёт тело заполненной формой.
            request.setValue("application/octet-stream", forHTTPHeaderField = "Content-Type")
        }
        headers.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
    }

    private fun parse(url: String) = requireNotNull(NSURL.URLWithString(url)) { "Непонятный адрес" }

    private companion object {
        const val SILENCE_SECONDS = 30.0

        /** Тишину в WebSocket раньше заметит тот, кто его открыл. */
        const val SOCKET_SILENCE_SECONDS = 60.0
        const val LONGEST_MESSAGE = 16L * 1024 * 1024
    }
}

/** WebSocket система открывает только по `ws` и `wss`, а адрес сервера приходит с `http`. */
internal fun webSocketUrl(url: String): String = if (url.startsWith("http", ignoreCase = true)) "ws" + url.drop("http".length) else url

/** Всё, что происходит в одном [NSURLSession], приходит по очереди. */
private fun eventQueue() = NSOperationQueue().apply { maxConcurrentOperationCount = 1 }

/** Как у OkHttp на Android: ни кеша, ни cookie. */
private fun session(delegate: NSURLSessionDelegateProtocol, silenceSeconds: Double, events: NSOperationQueue): NSURLSession {
    val settings = NSURLSessionConfiguration.ephemeralSessionConfiguration.apply {
        timeoutIntervalForRequest = silenceSeconds
        requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
        URLCache = null
        HTTPCookieStorage = null
        HTTPShouldSetCookies = false
    }
    return NSURLSession.sessionWithConfiguration(settings, delegate, events)
}
