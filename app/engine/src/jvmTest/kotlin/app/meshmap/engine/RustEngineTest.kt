package app.meshmap.engine

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Проверяет стык Kotlin и Rust: все сообщения понятны обеим сторонам. */
class RustEngineTest {

    private var steadyMs = 1_000L
    private val files = mutableListOf<File>()

    /** Телефон с одним возможным соединением. */
    private inner class Phone(callsign: String) {
        val database: File = File.createTempFile("meshmap", ".db").also(files::add)
        var engine = RustEngine(database) { steadyMs }
        var peer: Phone? = null
        val outbox = ArrayDeque<String>()
        var service: String? = null

        init {
            engine.restore()
            send(Event.SetCallsign(callsign))
        }

        val game get() = assertNotNull(engine.snapshot().game)

        fun send(event: Event): Refusal? {
            val outcome = engine.dispatch(event)
            outcome.actions.forEach {
                when (it) {
                    is Action.Send -> outbox += it.data
                    is Action.StartRadio -> service = it.service
                    else -> Unit
                }
            }
            return outcome.refusal
        }
    }

    private fun link(a: Phone, b: Phone) {
        a.peer = b
        b.peer = a
        a.send(Event.LinkUp(link = 1, outgoing = true, mtu = 247))
        b.send(Event.LinkUp(link = 1, outgoing = false, mtu = 247))
    }

    private fun run(seconds: Int, vararg phones: Phone) = repeat(seconds) {
        steadyMs += 1_000
        phones.forEach { it.send(Event.Tick) }
        while (phones.any { it.outbox.isNotEmpty() }) {
            for (phone in phones) {
                val packet = phone.outbox.removeFirstOrNull() ?: continue
                phone.peer?.send(Event.Packet(link = 1, packet))
            }
        }
    }

    @AfterTest
    fun cleanUp() = files.forEach(File::delete)

    @Test
    fun `two phones meet and share everything`() {
        val raven = Phone("Ворон")
        val fox = Phone("Лис")
        raven.send(Event.CreateSquad("Северный", durationSecs = 7L * 24 * 60 * 60))
        assertNull(fox.send(Event.JoinSquad(raven.game.code)))
        assertEquals(assertNotNull(raven.service), fox.service)

        link(raven, fox)
        run(20, raven, fox)
        assertEquals(setOf("Ворон", "Лис"), raven.game.players.mapNotNull { it.callsign }.toSet())
        assertEquals(raven.game.me, fox.game.captain)

        val now = System.currentTimeMillis()
        fox.send(Event.LinkRssi(link = 1, rssi = -50))
        fox.send(Event.Fix(1.0, 2.0, course = 90.0, speed = 1.0, accuracy = 4.0, gpsTimeMs = now))
        fox.send(Event.SetVitals(Vitals.WOUNDED))
        fox.send(Event.PlaceMarker(1.001, 2.001, MarkerKind.Sniper, lifetimeSecs = 900))
        raven.send(Event.WatchTrail(fox.game.me, on = true))
        run(20, raven, fox)

        val seen = raven.game.others.single()
        assertEquals(Vitals.Wounded, seen.vitals)
        // Точка пока одна: от неё след дотянется до знака бойца.
        assertEquals(true to 1, seen.trailOn to seen.trail.single().points.size)
        assertEquals(1.0, assertNotNull(seen.place).lat, absoluteTolerance = 1e-5)
        val marker = raven.game.markers.single()
        assertEquals(MarkerKind.Sniper, marker.kind)
        assertEquals("Лис", marker.authorCallsign)

        raven.send(Event.ProlongMarker(marker.author, marker.slot, bySecs = 300))
        run(10, raven, fox)
        assertTrue(fox.game.markers.single().expiresAt > marker.expiresAt)
        fox.send(Event.RemoveMarker(marker.slot))
        run(10, raven, fox)
        assertTrue(raven.game.markers.isEmpty())

        val violet = Paint.Own(0x7A5CFF)
        fox.send(Event.SetColor(violet))
        run(10, raven, fox)
        assertEquals(violet, raven.game.others.single().color)
    }

    @Test
    fun `buttons are changed here and seen by the neighbour`() {
        val raven = Phone("Ворон")
        val fox = Phone("Лис")
        val standard = listOf(Vitals.Alive, Vitals.Wounded, Vitals.Dead)
        assertEquals(standard, fox.engine.snapshot().buttons)
        raven.send(Event.CreateSquad("Северный", durationSecs = 86_400))
        fox.send(Event.JoinSquad(raven.game.code))
        link(raven, fox)

        val rest = Vitals(3, "Отдых", sign = 1, Paint.Own(0x7A5CFF))
        fox.send(Event.PutButton(id = null, rest.title, rest.sign, rest.paint))
        fox.send(Event.SetVitals(rest.id))
        run(20, raven, fox)
        assertEquals(rest, raven.game.others.single().vitals)

        fox.send(Event.RemoveButton(rest.id))
        fox.send(Event.RemoveButton(Vitals.WOUNDED))
        run(20, raven, fox)
        assertEquals(Vitals.Alive, raven.game.others.single().vitals)
        assertEquals(listOf(Vitals.Wounded), fox.engine.snapshot().removedButtons)
        fox.send(Event.RestoreButton(Vitals.WOUNDED))
        assertEquals(standard, fox.engine.snapshot().buttons)
    }

    @Test
    fun `captain sets the pace for everybody`() {
        val raven = Phone("Ворон")
        val fox = Phone("Лис")
        raven.send(Event.CreateSquad("Северный", durationSecs = 86_400))
        fox.send(Event.JoinSquad(raven.game.code))
        link(raven, fox)
        run(20, raven, fox)
        val usual = fox.game.pace.rule

        // Меняем по одному числу: два других равны обычным и всё равно должны дойти.
        listOf(usual.copy(everySecs = 25), usual.copy(driftM = 5), usual.copy(pauseSecs = 3), usual).forEach { pace ->
            raven.send(Event.SetPace(pace))
            run(20, raven, fox)
            assertEquals(pace, raven.game.pace.rule)
            assertEquals(pace to raven.game.me, fox.game.pace.run { rule to setBy })
        }
        fox.send(Event.SetPace(usual.copy(everySecs = 60)))
        assertEquals(usual, fox.game.pace.rule, "частоту меняет только капитан")
    }

    @Test
    fun `code change and own marker reach the neighbour`() {
        val raven = Phone("Ворон")
        val fox = Phone("Лис")
        raven.send(Event.CreateSquad("Северный", durationSecs = 86_400))
        fox.send(Event.JoinSquad(raven.game.code))
        link(raven, fox)
        run(20, raven, fox)
        val oldCode = raven.game.code
        raven.send(Event.ChangeCode())
        run(20, raven, fox)
        assertTrue(raven.game.code != oldCode)
        assertEquals(raven.game.code, fox.game.code)

        val image = ByteArray(3_000) { it.toByte() }
        fox.send(Event.PlaceOwnMarker(1.0, 2.0, "Склад", Base64.getEncoder().encodeToString(image), lifetimeSecs = 900))
        run(20, raven, fox)
        val marker = raven.game.markers.single()
        assertEquals("Склад", marker.title)
        assertContentEquals(image, raven.engine.picture(assertNotNull(marker.picture)))
        assertEquals(1, raven.engine.links().epoch)
        assertTrue(raven.engine.links().links.single().inStep)

        raven.send(Event.ChangeCode(remove = fox.game.me))
        run(20, raven, fox)
        assertTrue(fox.game.lockedOut)
        assertEquals(1, raven.game.players.size)
    }

    @Test
    fun `map is offered, downloaded and declined`() {
        val raven = Phone("Ворон")
        val fox = Phone("Лис")
        raven.send(Event.CreateSquad("Северный", durationSecs = 86_400))
        fox.send(Event.JoinSquad(raven.game.code))
        raven.send(Event.PeerSeen(fox.game.me, rssi = -70))
        raven.send(Event.PeerSeen(fox.game.me))
        link(raven, fox)
        run(20, raven, fox)

        val content = ByteArray(50_000) { (it * 7).toByte() }
        val source = File.createTempFile("meshmap", ".kmz").also(files::add).apply { writeBytes(content) }
        val place = MapPlace(scale = 1.5, turn = 30.0, dx = 0.1, dy = -0.2)
        assertEquals(Refusal.MapUnreadable, raven.send(Event.ShareMap("нет такого", "a.kmz", place = null, opacity = 1.0)))
        assertNull(raven.send(Event.ShareMap(source.path, "Полигон.kmz", place, opacity = 0.6)))
        run(5, raven, fox)
        assertTrue(raven.game.offers.isEmpty())
        val offer = fox.game.offers.single()
        val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
        assertEquals(MapOffer(hash, "Полигон.kmz", 50_000, raven.game.me, place, 0.6, OfferState.Offered), offer)

        val into = File.createTempFile("meshmap", ".part").also(files::add)
        fox.send(Event.AcceptMap(offer.map, into.path))
        assertEquals(OfferState.Loading, fox.game.offers.single().state)
        run(20, raven, fox)
        assertEquals(OfferState.Done to 1.0, fox.game.offers.single().run { state to progress })
        assertContentEquals(content, into.readBytes())
        fox.send(Event.DeclineMap(offer.map))
        assertTrue(fox.game.offers.isEmpty())

        val huge = File.createTempFile("meshmap", ".kmz").also(files::add)
        RandomAccessFile(huge, "rw").use { it.setLength(20L * 1024 * 1024 + 1) }
        assertEquals(Refusal.MapTooBig, raven.send(Event.ShareMap(huge.path, "a.kmz", place = null, opacity = 1.0)))
        source.writeBytes(byteArrayOf(1, 2, 3))
        raven.send(Event.ShareMap(source.path, "b.kml", place = null, opacity = 1.0))
        run(5, raven, fox)
        assertNull(fox.game.offers.single().place)
        listOf(raven, fox).forEach { it.engine.close() }
    }

    @Test
    fun `track is recorded while the game is open`() {
        val phone = Phone("Кедр")
        phone.send(Event.OpenSolo)
        phone.send(Event.RecordTrack(on = true))
        phone.send(Event.Fix(1.0, 2.0, course = 0.0, speed = 1.0, accuracy = 4.0, gpsTimeMs = null))
        phone.send(Event.SetVitals(Vitals.WOUNDED))
        assertNotNull(phone.engine.snapshot().recording.startedAt)
        phone.send(Event.LeaveGame)
        val track = phone.engine.snapshot().tracks.single()
        assertEquals(1.0, phone.engine.track(track.id).points.single().place.lat)
        phone.send(Event.WatchTrails(on = true))
        phone.send(Event.DeleteTrack(track.id))
        assertTrue(phone.engine.snapshot().tracks.isEmpty())
        phone.engine.close()
    }

    @Test
    fun `game survives a restart and can be left and resumed`() {
        val phone = Phone("Кедр")
        phone.send(Event.CreateSquad("Южный", durationSecs = 86_400))
        val id = phone.game.id
        phone.engine.close()
        phone.engine = RustEngine(phone.database) { steadyMs }
        assertTrue(phone.engine.restore().actions.any { it is Action.StartRadio })
        assertEquals(id, phone.game.id)

        phone.send(Event.LeaveGame)
        assertNull(phone.engine.snapshot().game)
        assertEquals(id, phone.engine.snapshot().games.single().id)
        phone.send(Event.ResumeGame(id))
        assertEquals("Южный", phone.game.name)
        phone.send(Event.LeaveGame)
        phone.send(Event.DeleteGame(id))
        assertTrue(phone.engine.snapshot().games.isEmpty())
        phone.send(Event.OpenSolo)
        assertTrue(phone.game.solo)
        assertEquals(Refusal.NotAnInvite, phone.send(Event.JoinSquad("https://example.com")))
        phone.engine.close()
    }
}
