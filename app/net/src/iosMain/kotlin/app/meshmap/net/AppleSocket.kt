package app.meshmap.net

import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSLock
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionWebSocketCloseCode
import platform.Foundation.NSURLSessionWebSocketCloseCodeInvalid
import platform.Foundation.NSURLSessionWebSocketCloseCodeNormalClosure
import platform.Foundation.NSURLSessionWebSocketDelegateProtocol
import platform.Foundation.NSURLSessionWebSocketMessage
import platform.Foundation.NSURLSessionWebSocketTask
import platform.darwin.NSObject

/** Раздаёт события сети открытым WebSocket. */
internal class OpenSockets : NSObject(), NSURLSessionWebSocketDelegateProtocol {
    private val lock = NSLock()
    private val running = mutableMapOf<ULong, AppleSocket>()

    fun start(socket: AppleSocket) {
        lock.held { running[socket.task.taskIdentifier] = socket }
        socket.task.resume()
    }

    private fun of(task: NSURLSessionTask) = lock.held { running[task.taskIdentifier] }

    override fun URLSession(session: NSURLSession, webSocketTask: NSURLSessionWebSocketTask, didOpenWithProtocol: String?) {
        of(webSocketTask)?.opened()
    }

    override fun URLSession(
        session: NSURLSession,
        webSocketTask: NSURLSessionWebSocketTask,
        didCloseWithCode: NSURLSessionWebSocketCloseCode,
        reason: NSData?,
    ) {
        of(webSocketTask)?.finish("закрыто, код $didCloseWithCode")
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        lock.held { running.remove(task.taskIdentifier) }?.failed(didCompleteWithError)
    }
}

/** [events]: очередь, в которой система сообщает новости. Слушателя зовём только из неё, поэтому порядок не путается. */
internal class AppleSocket(
    val task: NSURLSessionWebSocketTask,
    private val listener: SocketListener,
    private val events: NSOperationQueue,
) : Socket {
    /** Держит всё, что ниже. */
    private val lock = NSRecursiveLock()
    private val waiting = ArrayDeque<NSURLSessionWebSocketMessage>()
    private var isOpen = false
    private var sending = false
    private var closing = false
    private var over = false

    override fun send(text: String): Boolean = enqueue(NSURLSessionWebSocketMessage(string = text))

    override fun send(bytes: ByteArray): Boolean = enqueue(NSURLSessionWebSocketMessage(data = bytes.toNSData()))

    private fun enqueue(message: NSURLSessionWebSocketMessage): Boolean = lock.held {
        if (closing || over) return false
        waiting += message
        pump()
        true
    }

    override fun close(): Boolean = lock.held {
        if (closing || over) return false
        closing = true
        pump()
        true
    }

    override fun cancel() {
        task.cancel()
        finishLater("оборвано")
    }

    /** Отправляет по одному: так порядок не зависит от системы, а прощание уходит последним. */
    private fun pump(): Unit = lock.held {
        if (!isOpen || sending || over) return
        val message = waiting.removeFirstOrNull()
        if (message == null) {
            if (closing) {
                task.cancelWithCloseCode(NSURLSessionWebSocketCloseCodeNormalClosure, reason = null)
                finishLater("закрыто, код $NSURLSessionWebSocketCloseCodeNormalClosure")
            }
            return
        }
        sending = true
        task.sendMessage(message) { error ->
            lock.held { sending = false }
            if (error == null) pump() else failed(error)
        }
    }

    // --- Новости

    fun opened() {
        lock.held {
            if (over) return
            isOpen = true
        }
        listener.onOpen()
        pump()
        receive()
    }

    private fun receive() {
        task.receiveMessageWithCompletionHandler { message, error ->
            if (message == null) {
                failed(error)
            } else if (!lock.held { over }) {
                message.string?.let(listener::onText)
                message.data?.let { listener.onBytes(it.toByteArray()) }
                receive()
            }
        }
    }

    fun failed(error: NSError?) {
        val status = (task.response as? NSHTTPURLResponse)?.statusCode
        finish(
            when {
                task.closeCode != NSURLSessionWebSocketCloseCodeInvalid -> "закрыто, код ${task.closeCode}"
                status != null && status != SWITCHED -> "ответ $status"
                else -> error?.brief() ?: "соединение закончилось"
            },
        )
    }

    fun finish(reason: String) {
        lock.held {
            if (over) return
            over = true
            waiting.clear()
        }
        listener.onClosed(reason)
    }

    private fun finishLater(reason: String) = events.addOperationWithBlock { finish(reason) }

    private companion object {
        const val SWITCHED = 101L
    }
}
