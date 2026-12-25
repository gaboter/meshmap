package app.meshmap.server

import java.io.DataInputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Ровно столько WebSocket, сколько нужно телефону. Отвечает на `ping`, а на `hello` списком телефонов, если [key] подошёл. */
internal class TinyServer(@Volatile var key: String) : AutoCloseable {
    @Volatile var phone = 7
    private val door = ServerSocket(0)
    private val sockets = mutableListOf<Socket>()

    /** Двоичные сообщения телефонов и `null` вместо закрытого соединения. */
    val packets = LinkedBlockingQueue<Result<String?>>()
    val address = "http://127.0.0.1:${door.localPort}"

    init {
        thread(isDaemon = true) {
            runCatching {
                while (true) door.accept().let { synchronized(sockets) { sockets += it }; thread(isDaemon = true) { runCatching { serve(it) } } }
            }
        }
    }

    fun next(): Result<String?>? = packets.poll(5, TimeUnit.SECONDS)

    override fun close() {
        door.close()
        synchronized(sockets) { sockets.forEach(Socket::close) }
    }

    private fun serve(socket: Socket) {
        val input = DataInputStream(socket.getInputStream().buffered())
        val headers = generateSequence { input.line().ifEmpty { null } }.toList()
        val asked = headers.first { it.startsWith("Sec-WebSocket-Key: ") }.substringAfter(": ")
        val accept = MessageDigest.getInstance("SHA-1").digest((asked + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeToByteArray())
        val out = socket.getOutputStream()
        out.write(
            "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${Base64.getEncoder().encodeToString(accept)}\r\n\r\n"
                .encodeToByteArray(),
        )
        while (true) {
            val (kind, body) = input.message()
            when (kind) {
                TEXT -> answer(body.decodeToString(), out)
                BINARY -> packets += Result.success(body.decodeToString())
                CLOSE -> {
                    packets += Result.success(null)
                    return
                }
            }
        }
    }

    private fun answer(text: String, out: OutputStream) {
        Regex(""""ping":(\d+)""").find(text)?.let { out.say("""{"pong":${it.groupValues[1]}}""") }
        val sealed = Regex(""""sealed":"([^"]+)"""").find(text)?.groupValues?.get(1) ?: return
        Seal(key).open(Base64.getDecoder().decode(sealed)) ?: return
        val status = Seal(key).close("""{"type":"status","phones":[$phone]}""".encodeToByteArray())
        out.say("""{"sealed":"${Base64.getEncoder().encodeToString(status)}"}""")
    }

    @Synchronized
    private fun OutputStream.say(text: String) {
        val body = text.encodeToByteArray()
        write(byteArrayOf((0x80 or TEXT).toByte(), 126) + ByteBuffer.allocate(2).putShort(body.size.toShort()).array() + body)
        flush()
    }

    private fun DataInputStream.line() = buildString {
        while (true) {
            val next = readByte().toInt().toChar()
            if (next == '\n') break
            if (next != '\r') append(next)
        }
    }

    /** От телефона сообщения приходят под маской. */
    private fun DataInputStream.message(): Pair<Int, ByteArray> {
        val kind = readUnsignedByte() and 0x0F
        val short = readUnsignedByte() and 0x7F
        val length = if (short == 126) readUnsignedShort() else short
        val mask = ByteArray(4).also(::readFully)
        val body = ByteArray(length).also(::readFully)
        return kind to ByteArray(length) { (body[it].toInt() xor mask[it % 4].toInt()).toByte() }
    }

    private companion object {
        const val TEXT = 1
        const val BINARY = 2
        const val CLOSE = 8
    }
}
