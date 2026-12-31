package app.meshmap.net

import kotlin.concurrent.Volatile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.Buffer
import okio.BufferedSource
import okio.IOException
import okio.Source
import okio.Timeout
import okio.buffer
import platform.Foundation.NSThread
import platform.posix.AF_INET
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_NOSIGPIPE
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.recv
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socklen_tVar

/** Сервер на одном порту этого же компьютера: [serve] занимается каждым, кто соединился. */
@OptIn(ExperimentalForeignApi::class)
internal class TinyHost(private val serve: (Guest) -> Unit) {
    private val door = platform.posix.socket(AF_INET, SOCK_STREAM, 0)
    val port: Int

    @Volatile private var closed = false

    init {
        port = memScoped {
            val address = alloc<sockaddr_in>()
            address.sin_family = AF_INET.convert()
            address.sin_addr.s_addr = LOOPBACK
            check(bind(door, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0)
            check(listen(door, 8) == 0)
            val size = alloc<socklen_tVar>().apply { value = sizeOf<sockaddr_in>().convert() }
            getsockname(door, address.ptr.reinterpret(), size.ptr)
            // В сети старший байт первый.
            address.sin_port.toInt().let { ((it and 0xFF) shl 8) or (it shr 8) }
        }
        thread {
            while (!closed) {
                val guest = accept(door, null, null)
                if (guest >= 0) thread { Guest(guest).use(serve) }
            }
        }
    }

    private fun thread(work: () -> Unit) = NSThread(block = work).start()

    fun close() {
        closed = true
        close(door)
    }

    private companion object {
        /** 127.0.0.1 */
        const val LOOPBACK = 0x0100007Fu
    }
}

@OptIn(ExperimentalForeignApi::class)
internal class Guest(private val socket: Int) : Source {
    val input: BufferedSource = (this as Source).buffer()

    init {
        memScoped {
            val on = alloc<IntVar>().apply { value = 1 }
            setsockopt(socket, SOL_SOCKET, SO_NOSIGPIPE, on.ptr, sizeOf<IntVar>().convert())
        }
    }

    /** Строки запроса до пустой. */
    fun headers(): List<String> = generateSequence { input.readUtf8LineStrict().ifEmpty { null } }.toList()

    fun say(text: String) = say(text.encodeToByteArray())

    fun say(bytes: ByteArray): Unit = bytes.usePinned {
        var sent = 0
        while (sent < bytes.size) {
            val count = platform.posix.send(socket, it.addressOf(sent), (bytes.size - sent).convert(), 0).toInt()
            if (count <= 0) return
            sent += count
        }
    }

    override fun read(sink: Buffer, byteCount: Long): Long {
        val chunk = ByteArray(minOf(byteCount, 8192L).toInt())
        val count = chunk.usePinned { recv(socket, it.addressOf(0), chunk.size.convert(), 0) }.toInt()
        if (count <= 0) return -1
        sink.write(chunk, 0, count)
        return count.toLong()
    }

    override fun timeout() = Timeout.NONE

    override fun close() {
        close(socket)
    }

    fun use(serve: (Guest) -> Unit) = try {
        serve(this)
    } catch (_: IOException) {
        // Телефон ушёл первым.
    } finally {
        close()
    }
}
