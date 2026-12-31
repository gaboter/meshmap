package app.meshmap.net

import okio.Buffer
import okio.IOException
import okio.Source
import okio.Timeout
import okio.buffer
import platform.Foundation.NSCondition
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSLock
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.darwin.NSObject

/** Раздаёт события сети запросам, которые их ждут. */
internal class Exchanges : NSObject(), NSURLSessionDataDelegateProtocol {
    private val lock = NSLock()
    private val running = mutableMapOf<ULong, Exchange>()

    fun start(task: NSURLSessionDataTask): Exchange {
        val exchange = Exchange(task)
        lock.held { running[task.taskIdentifier] = exchange }
        task.resume()
        return exchange
    }

    private fun of(task: NSURLSessionTask) = lock.held { running[task.taskIdentifier] }

    override fun URLSession(
        session: NSURLSession,
        dataTask: NSURLSessionDataTask,
        didReceiveResponse: NSURLResponse,
        completionHandler: (NSURLSessionResponseDisposition) -> Unit,
    ) {
        (didReceiveResponse as? NSHTTPURLResponse)?.let { of(dataTask)?.begin(it) }
        completionHandler(NSURLSessionResponseAllow)
    }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
        of(dataTask)?.add(didReceiveData.toByteArray())
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        lock.held { running.remove(task.taskIdentifier) }?.finish(didCompleteWithError)
    }

    /** На адрес без шифрования не переходим, даже если туда отправит сам сервер. */
    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        willPerformHTTPRedirection: NSHTTPURLResponse,
        newRequest: NSURLRequest,
        completionHandler: (NSURLRequest?) -> Unit,
    ) {
        val leavesTls = willPerformHTTPRedirection.URL?.scheme.isHttps() && !newRequest.URL?.scheme.isHttps()
        completionHandler(if (leavesTls) null else newRequest)
    }

    private fun String?.isHttps() = equals("https", ignoreCase = true)
}

/** Один запрос. Система складывает сюда ответ, а читают его в другом потоке, который может и отставать. */
internal class Exchange(private val task: NSURLSessionDataTask) : Source {
    /** Держит всё, что ниже. */
    private val door = NSCondition()
    private val ready = Buffer()
    private var response: NSHTTPURLResponse? = null
    private var received = 0L
    private var paused = false
    private var over = false
    private var failure: String? = null

    // --- Читатель

    fun answer(): HttpAnswer = door.held {
        while (response == null && !over) door.wait()
        Answer(response ?: throw IOException(failure ?: "Пустой ответ"), this)
    }

    override fun read(sink: Buffer, byteCount: Long): Long = door.held {
        while (ready.size == 0L && !over) door.wait()
        if (ready.size == 0L) {
            failure?.let { throw IOException(it) }
            return -1
        }
        ready.read(sink, byteCount).also {
            if (paused && ready.size < RESUME_BYTES) {
                paused = false
                task.resume()
            }
        }
    }

    override fun timeout(): Timeout = Timeout.NONE

    override fun close(): Unit = stop()

    /** Обрывает запрос и будит читателя. После ответа ничего не меняет. */
    fun stop() {
        door.held {
            over = true
            failure = "Запрос прерван"
            ready.clear()
            door.broadcast()
        }
        task.cancel()
    }

    // --- Сеть

    fun begin(response: NSHTTPURLResponse): Unit = door.held {
        this.response = response
        door.broadcast()
    }

    fun add(bytes: ByteArray): Unit = door.held {
        if (over) return
        ready.write(bytes)
        received += bytes.size
        // Карта весит сотни мегабайт: быстрая сеть не должна сложить её в память, пока медленный диск пишет.
        if (!paused && ready.size > PAUSE_BYTES) {
            paused = true
            task.suspend()
        }
        door.broadcast()
    }

    fun finish(error: NSError?): Unit = door.held {
        if (over) return
        over = true
        failure = when {
            error != null -> error.brief()
            isCutShort() -> "Ответ оборвался"
            else -> null
        }
        door.broadcast()
    }

    /** Обрыв система могла и не назвать ошибкой. Длина сжатого ответа не наша: распаковала его система. */
    private fun isCutShort(): Boolean {
        val response = response ?: return true
        val promised = response.expectedContentLength
        return promised > received && response.valueForHTTPHeaderField("Content-Encoding") == null
    }

    private class Answer(private val response: NSHTTPURLResponse, body: Source) :
        HttpAnswer(response.statusCode.toInt(), body.buffer()) {
        override fun header(name: String): String? = response.valueForHTTPHeaderField(name)
    }

    private companion object {
        const val PAUSE_BYTES = 1024 * 1024L
        const val RESUME_BYTES = 256 * 1024L
    }
}

/** Без описания: в нём бывает адрес, а в журнал он попасть не должен. */
internal fun NSError.brief(): String = "$domain $code"
