package app.meshmap.atlas

import app.meshmap.engine.Event
import app.meshmap.engine.Game
import app.meshmap.engine.LinkState
import app.meshmap.engine.MapOffer
import app.meshmap.engine.MapPlace
import app.meshmap.engine.OfferState
import app.meshmap.engine.Player
import app.meshmap.engine.Refusal
import app.meshmap.engine.Vitals
import app.meshmap.files.PickedFile
import app.meshmap.journal.Journal
import app.meshmap.server.MapServer
import app.meshmap.server.ServerBusy
import app.meshmap.server.ServerFile
import app.meshmap.server.ServerStatus
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class MapCourierTest {
    private val folder: File = Files.createTempDirectory("meshmap-courier").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shelf = FileMaps(File(folder, "maps"), { null }, scope)
    private val server = FakeServer()
    private val squad = FakeSquad()
    private val incoming = File(folder, "incoming")
    private val courier by lazy { MapCourier(incoming, server, shelf, squad.game, squad::request, Journal.Silent, scope, retryMs = 10) }

    private val bytes = """<?xml version="1.0"?><kml><Document><Placemark><Point><coordinates>30,60</coordinates></Point></Placemark></Document></kml>""".toByteArray()
    private val id = File(folder, "sample").apply { writeBytes(bytes) }.fingerprint()
    private val place = MapPlace(2.0, 30.0, 0.1, -0.2)
    private val file = ServerFile(id, "поле.kml", bytes.size.toLong(), place, 0.5f)
    private val offer = MapOffer(id, "поле.kml", bytes.size.toLong(), author = 2, place, 0.5, OfferState.Offered)

    private class Memory(override val name: String, private val bytes: ByteArray) : PickedFile {
        override val size = bytes.size.toLong()
        override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) {
            onChunk(bytes, bytes.size)
        }
    }

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(20_000) { block() } }

    private suspend fun row(state: IncomingState) = courier.maps.first { all -> all.any { it.state == state } }.single()

    private suspend fun myMap() = shelf.maps.first { it.isNotEmpty() }.single()

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        folder.deleteRecursively()
    }

    @Test
    fun `server map waits for the player and then follows the server`() = test {
        server.content = bytes
        server.files.value = listOf(file)
        assertEquals(IncomingMap(id, "поле.kml", file.bytes, onServer = true), row(IncomingState.Offered))
        delay(100)
        assertEquals(0, server.calls)

        courier.download(id)
        val map = myMap()
        assertTrue(map.shown)
        assertEquals(place.toMove() to 0.5f, map.move to map.opacity)
        courier.maps.first { it.isEmpty() }

        server.files.value = listOf(file.copy(place = null, opacity = 0.8f))
        shelf.maps.first { it.single().move == null && it.single().opacity == 0.8f }
        assertEquals(1, server.calls)

        // Выключили на сервере: скачанная остаётся.
        server.files.value = emptyList()
        delay(50)
        assertEquals(1, shelf.maps.value.size)
    }

    @Test
    fun `deleted map does not come back but can be downloaded again`() = test {
        server.content = bytes
        server.files.value = listOf(file)
        row(IncomingState.Offered)
        courier.download(id)
        shelf.delete(myMap().id)
        row(IncomingState.Offered)
        delay(100)
        assertTrue(shelf.maps.value.isEmpty())
        courier.download(id)
        myMap()
    }

    @Test
    fun `download survives breaks a busy server and a damaged file`() = test {
        server.content = bytes
        server.files.value = listOf(file)
        server.troubles += listOf(IOException("обрыв"), ServerBusy(10), IOException("обрыв"))
        server.damageFirst = true
        row(IncomingState.Offered)
        courier.download(id)
        myMap()
        assertEquals(5, server.calls)
        while (incoming.list().orEmpty().isNotEmpty()) delay(5)
    }

    @Test
    fun `hopeless download stops and can be continued`() = test {
        server.content = bytes
        server.files.value = listOf(file)
        repeat(5) { server.troubles += IOException("обрыв") }
        row(IncomingState.Offered)
        courier.download(id)
        row(IncomingState.Failed)
        courier.download(id)
        myMap()
    }

    @Test
    fun `download waits for the server and ends when there is none`() = test {
        server.content = bytes
        server.files.value = listOf(file)
        server.status.value = ServerStatus(ServerStatus.Phase.Lost, 0)
        row(IncomingState.Offered)
        courier.download(id)
        row(IncomingState.NoLink)
        assertEquals(0, server.calls)
        server.status.value = null
        row(IncomingState.Failed)
        server.files.value = emptyList()
        courier.maps.first { it.isEmpty() }
    }

    @Test
    fun `cancelled download frees the line and keeps what is ready`() = test {
        server.content = bytes
        server.hang = true
        server.files.value = listOf(file)
        row(IncomingState.Offered)
        courier.download(id)
        courier.maps.first { all -> all.any { it.state is IncomingState.Loading } }
        while (server.calls == 0) delay(5)
        courier.cancel(id)
        row(IncomingState.Offered)
        server.hang = false
        courier.download(id)
        myMap()
    }

    @Test
    fun `squad map is asked about once and lands with its place`() = test {
        squad.offer(offer)
        assertEquals(MapQuestion(id, "поле.kml", offer.bytes, "Гром", fromServer = false), courier.question.first { it != null })
        assertEquals(false, row(IncomingState.Offered).onServer)
        courier.download(id)
        val accepted = squad.asked<Event.AcceptMap>()
        assertEquals(id, accepted.map)
        squad.offer(offer.copy(state = OfferState.Loading, progress = 0.5))
        row(IncomingState.Loading(0.5f))
        assertNull(courier.question.value)

        squad.offer(offer.copy(state = OfferState.Failed))
        row(IncomingState.Failed)
        courier.download(id)
        while (squad.requests.count { it is Event.AcceptMap } < 2) delay(5)

        File(accepted.into).writeBytes(bytes)
        squad.offer(offer.copy(state = OfferState.Done))
        val map = myMap()
        assertEquals(place.toMove() to 0.5f, map.move to map.opacity)
        assertEquals(id, squad.asked<Event.DeclineMap>().map)
        squad.game.first { it?.offers?.isEmpty() == true }
        assertFalse(File(accepted.into).exists())
        assertEquals(1, shelf.maps.value.size)
    }

    @Test
    fun `known map is declined silently even while it is being counted`() = test {
        val added = assertNotNull(shelf.add(Memory("моя.kml", bytes)))
        val card = File(folder, "maps/${added.id}/map.json")
        card.writeText(card.readText().replace(""","fingerprint":"$id"""", ""))
        squad.offer(offer)
        val questions = mutableListOf<MapQuestion?>()
        val reopened = MapCourier(incoming, server, FileMaps(File(folder, "maps"), { null }, scope), squad.game, squad::request, Journal.Silent, scope)
        assertEquals(id, squad.asked<Event.DeclineMap>().map)
        repeat(20) { questions += reopened.question.value; delay(5) }
        assertTrue(questions.all { it == null })
        assertTrue(reopened.maps.value.isEmpty())
    }

    @Test
    fun `declined map is not asked about again and postponed one stays in the list`() = test {
        squad.offer(offer)
        courier.question.first { it != null }
        courier.postpone(id)
        courier.question.first { it == null }
        row(IncomingState.Offered)
        assertTrue(squad.requests.isEmpty())
        courier.decline(id)
        courier.maps.first { it.isEmpty() }
        assertNull(courier.question.value)
    }

    @Test
    fun `server is preferred when both have the map`() = test {
        server.content = bytes
        server.files.value = listOf(file)
        squad.offer(offer)
        assertEquals(true, courier.question.first { it != null }?.fromServer)
        assertEquals(true, row(IncomingState.Offered).onServer)
        courier.download(id)
        myMap()
        assertEquals(id, squad.asked<Event.DeclineMap>().map)
        assertTrue(squad.requests.none { it is Event.AcceptMap })
    }

    @Test
    fun `squad map goes by bluetooth while the server is away`() = test {
        server.files.value = listOf(file)
        server.status.value = ServerStatus(ServerStatus.Phase.Lost, 0)
        squad.offer(offer)
        assertEquals(false, courier.question.first { it != null }?.fromServer)
        courier.download(id)
        squad.asked<Event.AcceptMap>()
        assertEquals(0, server.calls)
    }

    @Test
    fun `damaged squad map is forgotten and not taken twice`() = test {
        squad.offer(offer)
        courier.question.first { it != null }
        courier.download(id)
        File(squad.asked<Event.AcceptMap>().into).writeText("не карта")
        squad.offer(offer.copy(state = OfferState.Done))
        squad.asked<Event.DeclineMap>()
        assertEquals(Adding.Failed("поле.kml", AddingFailure.UnknownFormat), shelf.adding.value)
        assertTrue(shelf.maps.value.isEmpty())
    }

    @Test
    fun `sharing sends the source file and says why it did not work`() = test {
        val map = assertNotNull(shelf.add(Memory("моя карта", bytes)))
        // Состояние отряда доходит до курьера не сразу.
        while (courier.share(map.copy(move = place.toMove(), opacity = 0.5f)) != Sharing.Sent) delay(5)
        val sent = squad.asked<Event.ShareMap>()
        assertEquals(Event.ShareMap(File(folder, "maps/${map.id}/source.kml").path, "моя карта.kml", place, 0.5), sent)

        squad.refusal = Refusal.MapTooBig
        assertEquals(Sharing.TooBig, courier.share(map))
        squad.refusal = Refusal.MapUnreadable
        assertEquals(Sharing.Unreadable, courier.share(map))
        squad.game.update { game -> game?.copy(players = game.players.map { it.copy(link = null) }) }
        while (courier.share(map) != Sharing.NobodyNear) delay(5)
    }

    @Test
    fun `old leftovers are removed`() = test {
        incoming.mkdirs()
        val fresh = File(incoming, "$id.part").apply { writeText("а") }
        val old = File(incoming, "${"0".repeat(64)}.part").apply { writeText("а"); setLastModified(1_000) }
        val taken = File(incoming, "taken.txt").apply { writeText("а") }
        courier.maps.value
        while (old.exists() || taken.exists()) delay(5)
        assertTrue(fresh.exists())
    }
}

private class FakeServer : MapServer {
    override val status = MutableStateFlow<ServerStatus?>(ServerStatus(ServerStatus.Phase.Online, 0))
    override val files = MutableStateFlow(emptyList<ServerFile>())
    var content = ByteArray(0)
    val troubles = ArrayDeque<IOException>()
    var damageFirst = false
    @Volatile var hang = false
    @Volatile var calls = 0

    override suspend fun download(file: ServerFile, into: File, onProgress: (bytes: Long) -> Unit) {
        calls++
        if (hang) awaitCancellation()
        troubles.removeFirstOrNull()?.let { throw it }
        into.writeBytes(if (damageFirst) content.reversedArray() else content)
        damageFirst = false
        onProgress(into.length())
    }
}

/** Отвечает как ядро: отклонённое предложение пропадает. */
private class FakeSquad {
    private fun player(id: Long, callsign: String, link: LinkState?) =
        Player(id = id, callsign = callsign, vitals = Vitals.Alive, link = link, lastHeard = 0)

    val game = MutableStateFlow<Game?>(
        Game(
            id = 1, name = "Отряд", solo = false, code = "", me = 1, markers = emptyList(),
            players = listOf(player(1, "Я", null), player(2, "Гром", LinkState.Good)),
        ),
    )
    val requests = java.util.concurrent.CopyOnWriteArrayList<Event.Command>()
    var refusal: Refusal? = null

    fun offer(offer: MapOffer) = game.update { it?.copy(offers = listOf(offer)) }

    fun request(command: Event.Command): Refusal? {
        requests += command
        if (command is Event.DeclineMap) game.update { game -> game?.copy(offers = game.offers.filter { it.map != command.map }) }
        return refusal
    }

    suspend inline fun <reified T : Event.Command> asked(): T {
        while (true) {
            requests.filterIsInstance<T>().lastOrNull()?.let { return it }
            delay(5)
        }
    }
}
