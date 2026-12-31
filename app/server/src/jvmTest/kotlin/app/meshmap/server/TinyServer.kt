package app.meshmap.server

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** То же, что делает компьютер, см. «Файл идёт частями» в договоре. Части до [first] пропущены. */
internal fun sealedFile(key: ByteArray, parts: List<ByteArray>, first: Int = 0): ByteArray {
    val bytes = ByteArrayOutputStream()
    val out = DataOutputStream(bytes)
    parts.withIndex().drop(first).forEach { (number, part) ->
        val nonce = ByteArray(12) { number.toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(ByteBuffer.allocate(5).putInt(number).put(if (number == parts.lastIndex) 1 else 0).array())
        val sealed = nonce + cipher.doFinal(part)
        out.writeInt(sealed.size)
        out.write(sealed)
    }
    return bytes.toByteArray()
}

/** Ровно столько WebSocket, сколько нужно телефону. Отвечает на `ping`, а на `hello` списком телефонов, если [key] подошёл. */
internal class TinyServer(@Volatile var key: String) : AutoCloseable {
    @Volatile var phone = 7

    /** Письмо со списком карт, уходит вслед за списком телефонов. */
    @Volatile var maps: String? = null

    /** Единственный файл, который можно скачать. */
    @Volatile var file = ByteArray(0)

    /** Как ответить на следующие запросы файла. Когда кончатся, отдаёт его целиком. */
    val answers = LinkedBlockingQueue<FileAnswer>()

    /** Какие адреса файлов спрашивали. */
    val asked = LinkedBlockingQueue<String>()

    /** Адреса и тела запросов POST. */
    val posts = LinkedBlockingQueue<Pair<String, ByteArray>>()

    /** Код ответа на них. */
    @Volatile var postAnswer = 204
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
        val path = headers.first().split(' ')[1]
        if (path.startsWith("/files/")) return socket.use { sendFile(path, it.getOutputStream()) }
        if (headers.first().startsWith("POST ")) return socket.use { takePost(path, headers, input, it.getOutputStream()) }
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
        listOfNotNull("""{"type":"status","phones":[$phone]}""", maps).forEach { letter ->
            val closed = Seal(key).close(letter.encodeToByteArray())
            out.say("""{"sealed":"${Base64.getEncoder().encodeToString(closed)}"}""")
        }
    }

    private fun takePost(path: String, headers: List<String>, input: DataInputStream, out: OutputStream) {
        val size = headers.first { it.startsWith("Content-Length: ") }.substringAfter(": ").toInt()
        posts += path to ByteArray(size).also(input::readFully)
        out.write("HTTP/1.1 $postAnswer Answer\r\nConnection: close\r\n${if (postAnswer == 204) "" else "Content-Length: 0\r\n"}\r\n".encodeToByteArray())
    }

    private fun sendFile(path: String, out: OutputStream) {
        asked += path
        val answer = answers.poll() ?: FileAnswer.Whole
        if (answer == FileAnswer.Busy) return out.write("HTTP/1.1 503 Busy\r\nRetry-After: 2\r\nContent-Length: 0\r\n\r\n".encodeToByteArray())
        val parts = file.asList().chunked(Seal.PART) { it.toByteArray() }
        val body = sealedFile(Base64.getDecoder().decode(key), parts, first = path.substringAfter("from=").toInt())
        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".encodeToByteArray())
        // Обрыв посреди второй части.
        out.write(if (answer == FileAnswer.Cut) body.copyOf(Seal.PART + Seal.PART / 2) else body)
        out.flush()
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

internal enum class FileAnswer { Whole, Cut, Busy }
