package app.meshmap.net

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.encodeUtf8
import okio.IOException

/** Настоящая сеть, только внутри одного компьютера. */
class AppleNetTest {
    private val net = AppleNet()
    private val hosts = mutableListOf<TinyHost>()

    private fun host(serve: (Guest) -> Unit) = TinyHost(serve).also(hosts::add)

    private val TinyHost.address get() = "http://127.0.0.1:$port"

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, block) }

    @AfterTest
    fun stop() = hosts.forEach(TinyHost::close)

    @Test
    fun largeBodyArrivesWholeEvenWhenItIsReadSlowly() = test {
        val body = ByteArray(5_000_000) { (it / 1000).toByte() }
        val host = host {
            it.headers()
            it.say("HTTP/1.1 200 OK\r\nX-Kind: map\r\nContent-Length: ${body.size}\r\n\r\n")
            it.say(body)
        }
        val read = net.send(HttpRequest(host.address)) { answer ->
            assertEquals("map", answer.header("x-kind"))
            platform.posix.sleep(1u)
            answer.body.readByteArray()
        }
        assertContentEquals(body, read)
    }

    @Test
    fun bodyCutShortIsAnError() = test {
        val host = host {
            it.headers()
            it.say("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nначало")
        }
        assertFailsWith<IOException> { net.send(HttpRequest(host.address)) { it.body.readByteArray() } }
    }

    @Test
    fun postAndRefusalComeThrough() = test {
        val host = host {
            val size = it.headers().first { line -> line.startsWith("Content-Length", ignoreCase = true) }.substringAfter(": ").toLong()
            val code = if (it.input.readUtf8(size) == "отряд") 409 else 400
            it.say("HTTP/1.1 $code No\r\nContent-Length: 0\r\n\r\n")
        }
        assertEquals(409, net.send(HttpRequest(host.address, body = "отряд".encodeToByteArray())) { it.code })
    }

    @Test
    fun closedPortSilenceAndCancelEndTheRequest() = test {
        val gone = host {}
        gone.close()
        assertFailsWith<IOException> { net.send(HttpRequest(gone.address)) { it.code } }

        val asked = Channel<Unit>(Channel.UNLIMITED)
        val silent = host {
            it.headers()
            asked.trySend(Unit)
            it.input.readByte()
        }
        assertFailsWith<IOException> { net.send(HttpRequest(silent.address, timeoutMs = 300)) { it.code } }

        asked.receive()

        val job = launch(Dispatchers.Default) { runCatching { net.send(HttpRequest(silent.address)) { it.code } } }
        asked.receive()
        withTimeout(3_000) { job.cancelAndJoin() }
    }

    @Test
    fun socketKeepsTheOrderAndSaysGoodbyeLast() = test {
        val heard = Channel<String>(Channel.UNLIMITED)
        val host = host { guest ->
            guest.shakeHands()
            while (true) {
                val (kind, body) = guest.frame()
                if (kind == PING) {
                    guest.say(byteArrayOf((0x80 or PONG).toByte(), body.size.toByte()) + body)
                    continue
                }
                heard.trySend(if (kind == CLOSE) "конец" else body.decodeToString())
                if (kind == CLOSE) break
                guest.say(byteArrayOf((0x80 or kind).toByte(), body.size.toByte()) + body)
            }
        }
        val news = Channel<String>(Channel.UNLIMITED)
        val socket = net.openSocket(host.address + "/mesh", Recorder(news))
        assertEquals("открыто", news.receive())
        assertTrue(socket.send("раз"))
        assertEquals("текст раз", news.receive())
        repeat(20) { assertTrue(socket.send("$it".encodeToByteArray())) }
        assertTrue(socket.close())
        assertEquals(false, socket.send("поздно"))
        // Если не дождёмся всего, по списку будет видно, чего не хватило.
        val all = mutableListOf<String>()
        withTimeoutOrNull(10_000) { while (all.lastOrNull() != "конец") all += heard.receive() }
        assertEquals(listOf("раз") + List(20) { "$it" } + "конец", all)
        while (!news.receive().startsWith("закрыто")) Unit
        socket.cancel()
        platform.posix.sleep(1u)
        assertTrue(news.tryReceive().isFailure)
    }

    @Test
    fun refusedSocketIsClosedOnce() = test {
        val host = host {
            it.headers()
            it.say("HTTP/1.1 403 No\r\nContent-Length: 0\r\n\r\n")
        }
        val news = Channel<String>(Channel.UNLIMITED)
        val socket = net.openSocket(host.address + "/mesh", Recorder(news))
        assertTrue(news.receive() != "открыто")
        assertEquals(false, socket.send("поздно"))
        platform.posix.sleep(1u)
        assertTrue(news.tryReceive().isFailure)
    }

    @Test
    fun schemeBecomesWebSocket() {
        assertEquals("ws://a:1/mesh", webSocketUrl("http://a:1/mesh"))
        assertEquals("wss://a/mesh", webSocketUrl("https://a/mesh"))
        assertEquals("ws://a", webSocketUrl("ws://a"))
    }

    private class Recorder(private val news: Channel<String>) : SocketListener {
        override fun onOpen() = put("открыто")
        override fun onText(text: String) = put("текст $text")
        override fun onBytes(bytes: ByteArray) = put("байты ${bytes.decodeToString()}")
        override fun onClosed(reason: String) = put("закрыто $reason")

        private fun put(event: String) {
            news.trySend(event)
        }
    }

    private fun Guest.shakeHands() {
        val key = headers().first { it.startsWith("Sec-WebSocket-Key", ignoreCase = true) }.substringAfter(": ")
        val accept = (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeUtf8().sha1().base64()
        say("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n")
    }

    /** Только короткие сообщения. От телефона они приходят под маской. */
    private fun Guest.frame(): Pair<Int, ByteArray> {
        val kind = input.readByte().toInt() and 0x0F
        val length = input.readByte().toInt() and 0x7F
        val mask = input.readByteArray(4)
        val body = input.readByteArray(length.toLong())
        return kind to ByteArray(length) { (body[it].toInt() xor mask[it % 4].toInt()).toByte() }
    }

    private companion object {
        const val CLOSE = 8
        const val PING = 9
        const val PONG = 10
    }
}
