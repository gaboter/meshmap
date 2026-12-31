package app.meshmap.server

import app.meshmap.engine.MapPlace
import app.meshmap.engine.ServerCard
import app.meshmap.journal.Journal
import app.meshmap.server.ServerStatus.Phase
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketException
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.net.SocketFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import okio.Path.Companion.toOkioPath

class WebSocketServerLinkTest {
    private val squad = key(1)
    private var crash: Throwable? = null
    private val scope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, error -> crash = error })
    private val wifi = CountingSockets()
    private val pastVpn = PastVpn()
    private val http = ServerHttp(OkHttpClient(), pastVpn)
    private val link = WebSocketServerLink(http.usual, PhoneInfo("Phone", "Android", "1"), Journal.Silent, scope, http.bypass)
    private val servers = mutableListOf<TinyServer>()

    private fun key(byte: Int) = Base64.getEncoder().encodeToString(ByteArray(32) { byte.toByte() })

    private fun server(key: String = squad) = TinyServer(key).also(servers::add)

    private fun target(vararg addresses: String, key: String = squad) =
        ServerTarget(ServerCard("id", "Штаб", addresses.toList(), key(9)), key, player = 5)

    private suspend fun up() = link.events.filterIsInstance<ServerEvent.LinkUp>().first().link

    private suspend fun online() = link.status.first { it?.phase == Phase.Online }

    private fun test(block: suspend () -> Unit) {
        runBlocking { withTimeout(40_000) { block() } }
        assertNull(crash)
    }

    @AfterTest
    fun stop() {
        scope.cancel()
        servers.forEach(TinyServer::close)
    }

    @Test
    fun goodbyeReachesTheServerBeforeTheLinkCloses() = test {
        val server = server()
        link.follow(target(server.address))
        val number = up()
        online()
        link.send(number, "прощай".encodeToByteArray())
        link.follow(null)
        assertEquals("прощай", server.next()?.getOrNull())
        assertEquals(Result.success(null), server.next())
        link.status.first { it == null }
    }

    @Test
    fun strangerAtTheHomeAddressDoesNotHoldThePhone() = test {
        val stranger = server(key(2))
        val ours = server()
        link.follow(target("не адрес", stranger.address, ours.address))
        assertEquals(setOf(7L), link.status.first { it?.phones?.isNotEmpty() == true }?.phones)
        assertEquals(Result.success(null), stranger.next())
    }

    @Test
    fun coreGetsANewLinkAfterRestart() = test {
        val server = server()
        link.follow(target(server.address))
        val first = up()
        online()
        link.restart()
        assertEquals(first + 1, up())
        online()
    }

    @Test
    fun serverThatLearnsTheNewCodeLaterStillAnswers() = test {
        val server = server()
        link.follow(target(server.address))
        online()
        link.follow(target(server.address, key = key(3)))
        server.phone = 8
        server.key = key(3)
        link.status.first { it?.phones == setOf(8L) }
    }

    @Test
    fun homeServerIsReachedPastTheVpn() = test {
        turnVpnOn(wifi)
        link.follow(target(server().address))
        online()
        assertEquals(1, wifi.made)
    }

    @Test
    fun forbiddenBypassFallsBackToTheUsualWay() = test {
        turnVpnOn(CountingSockets(forbidden = true))
        link.follow(target(server().address))
        online()
    }

    @Test
    fun withoutVpnThereIsOnlyTheUsualWay() = test {
        turnVpnOn(wifi)
        pastVpn.vpnIsOn = false
        link.follow(target(server().address))
        online()
        assertEquals(0, wifi.made)
    }

    @Test
    fun internetServerIsReachedPastTheVpnThatDoesNotLetThrough() = test {
        val address = server().address.replace("127.0.0.1", "meshmap.test")
        turnVpnOn(wifi)
        link.follow(target(address))
        online()
        assertEquals(1, wifi.made)
    }

    /** Имя `meshmap.test` знает только сеть без VPN. */
    private fun turnVpnOn(sockets: SocketFactory) {
        pastVpn.network = PlainNetwork(sockets) { listOf(InetAddress.getLoopbackAddress()) }
        pastVpn.vpnIsOn = true
    }

    @Test
    fun hurryTriesAgainAtOnce() = test {
        val server = server()
        val address = server.address
        server.close()
        link.follow(target(address))
        link.status.first { it?.trying == true }
        link.status.first { it?.trying == false }
        link.hurry()
        link.status.first { it?.trying == true }
    }

    private val fingerprint = "ab".repeat(32)

    @Test
    fun mapsComeWithTheirPlaceAndStrangeOnesAreSkipped() = test {
        val server = server()
        server.maps = """{"type":"maps","maps":[
            {"id":"$fingerprint","name":"поле.kmz","bytes":5,"place":{"scale":2.0,"turn":30.0,"dx":0.1,"dy":-0.2},"opacity":0.5},
            {"id":"${"cd".repeat(32)}","name":"лес.kml","bytes":7,"place":null,"opacity":1.0},
            {"id":"../../чужое","name":"а","bytes":1,"opacity":1.0}]}"""
        link.follow(target(server.address))
        assertEquals(
            listOf(
                ServerFile(fingerprint, "поле.kmz", 5, MapPlace(2.0, 30.0, 0.1, -0.2), 0.5f),
                ServerFile("cd".repeat(32), "лес.kml", 7),
            ),
            link.files.first { it.isNotEmpty() },
        )
    }

    @Test
    fun brokenDownloadContinuesFromTheMissingPart() = test {
        val server = server()
        server.file = ByteArray(Seal.PART * 2 + 100) { (it / 1000).toByte() }
        server.answers += listOf(FileAnswer.Cut, FileAnswer.Busy)
        link.follow(target(server.address))
        online()
        val into = File.createTempFile("meshmap", ".part").apply { deleteOnExit() }
        val file = ServerFile(fingerprint, "поле.kmz", server.file.size.toLong())

        assertFailsWith<IOException> { link.download(file, into.toOkioPath()) {} }
        assertEquals(Seal.PART.toLong(), into.length())
        assertEquals(2_000, assertFailsWith<ServerBusy> { link.download(file, into.toOkioPath()) {} }.waitMs)

        // Телефон выключили посреди записи части.
        into.appendBytes(ByteArray(10))
        val progress = mutableListOf<Long>()
        link.download(file, into.toOkioPath(), progress::add)
        assertContentEquals(server.file, into.readBytes())
        assertEquals(Seal.PART.toLong() to file.bytes, progress.first() to progress.last())
        assertEquals(progress.sorted(), progress)
        // Ход виден и внутри части: на медленной связи она идёт долго.
        assertTrue(progress.any { it % Seal.PART != 0L && it < file.bytes })
        assertEquals(listOf(0, 1, 1).map { "/files/$fingerprint?from=$it" }, server.asked.toList())

        // Готовый файл второй раз не качаем.
        link.download(file, into.toOkioPath()) {}
        assertEquals(3, server.asked.size)
    }

    @Test
    fun journalComesPackedAndSealed() = test {
        val server = server()
        link.follow(target(server.address))
        online()
        val lines = "строка\n".repeat(1_000).encodeToByteArray()
        link.sendJournal(lines)
        val (path, body) = server.posts.remove()
        assertEquals("/logs?player=5", path)
        val packed = requireNotNull(Seal(squad).open(body))
        assertContentEquals(lines, GZIPInputStream(packed.inputStream()).readBytes())
    }

    @Test
    fun squadIsHandedToTheComputer() = test {
        val server = server()
        val gone = server().also(TinyServer::close)
        val card = ServerCard("id", "Штаб", listOf("не адрес", gone.address, server.address), key(9))
        assertEquals(HandOver.Done, link.handOver(card, "код"))
        val (path, body) = server.posts.remove()
        assertEquals("/join" to "код", path to Seal(key(9)).open(body)?.decodeToString())
        server.postAnswer = 409
        assertEquals(HandOver.Busy, link.handOver(card, "код"))
        server.postAnswer = 403
        assertEquals(HandOver.NoAnswer, link.handOver(card, "код"))
    }

    @Test
    fun coreCanHangUp() = test {
        val server = server()
        link.follow(target(server.address))
        val number = up()
        online()
        link.disconnect(number)
        link.status.first { it?.phase == Phase.Lost }
        assertEquals(Result.success(null), server.next())
    }
}

/** Считает, сколько соединений прошло через неё. С [forbidden] ведёт себя как VPN, который не пускает мимо себя. */
private class CountingSockets(private val forbidden: Boolean = false) : SocketFactory() {
    var made = 0

    override fun createSocket(): Socket {
        if (forbidden) throw SocketException("Operation not permitted")
        made++
        return Socket()
    }

    override fun createSocket(host: String, port: Int) = error("не нужно")
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) = error("не нужно")
    override fun createSocket(host: InetAddress, port: Int) = error("не нужно")
    override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress, localPort: Int) = error("не нужно")
}
