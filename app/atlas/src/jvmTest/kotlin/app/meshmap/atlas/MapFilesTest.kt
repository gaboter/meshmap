package app.meshmap.atlas

import androidx.compose.ui.graphics.ImageBitmap
import app.meshmap.engine.Place
import app.meshmap.files.PickedFile
import app.meshmap.files.compress
import app.meshmap.geo.Bounds
import app.meshmap.geo.Pin
import app.meshmap.geo.Polyline
import app.meshmap.geo.TileFile
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MapFilesTest {

    private val folder: File = Files.createTempDirectory("meshmap-maps").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val maps = FileMaps(folder, readTiles = { null }, scope, disk)

    private class Memory(override val name: String, private val bytes: ByteArray) : PickedFile {
        override val size = bytes.size.toLong()
        override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) {
            onChunk(bytes, bytes.size)
        }
    }

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private fun kml(body: String) = """<?xml version="1.0"?><kml xmlns:gx="x"><Document><name>Поле</name>$body</Document></kml>"""

    @Test
    fun `drawings are read with their styles`() {
        val text = kml(
            """<Style id="red"><LineStyle><color>ff0000ff</color><width>4</width></LineStyle></Style>
            <StyleMap id="map"><Pair><key>normal</key><styleUrl>#red</styleUrl></Pair></StyleMap>
            <Placemark><name>Штаб</name><Point><coordinates>30.5,60.1,0</coordinates></Point></Placemark>
            <Placemark><styleUrl>#map</styleUrl><LineString><coordinates>30,60 31,61</coordinates></LineString></Placemark>
            <Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>30,60 31,60 31,61 30,60</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>""",
        )
        val drawing = KmlReader.read(text.byteInputStream()).drawing
        assertEquals(Pin(Place(60.1, 30.5), "Штаб"), drawing.pins.single())
        assertEquals(Polyline(listOf(Place(60.0, 30.0), Place(61.0, 31.0)), 0xFFFF0000, 4f), drawing.strokes.single())
        assertEquals(4, drawing.areas.single().edge.size)
    }

    @Test
    fun `rotated overlay turns counter clockwise`() {
        val corners = rotatedCorners(Bounds(-1.0, -2.0, 1.0, 2.0), counterClockwise = 90.0)
        assertEquals(-2.0, corners[0].lat, 1e-9)
        assertEquals(-1.0, corners[0].lon, 1e-9)
    }

    @Test
    fun `placed picture survives as kmz`() = runBlocking {
        val picture = checkNotNull(ImageBitmap(64, 32).compress(100_000))
        assertTrue(maps.startDraft(Memory("озеро.webp", picture)))
        assertEquals("озеро", maps.draft.value?.name)
        val corners = listOf(Place(60.2, 30.0), Place(60.2, 30.4), Place(60.0, 30.4), Place(60.0, 30.0))
        val saved = assertNotNull(maps.saveDraft("Озеро & лес", corners))
        val shared = File(assertNotNull(maps.sourceOf(saved.id)))
        assertEquals("Озеро & лес.kmz", shared.name)

        val again = assertNotNull(maps.add(Memory(shared.name, shared.readBytes())))
        assertEquals(corners, again.drawing.images.single().corners)
        assertNotNull(again.thumbnail)

        val reopened = FileMaps(folder, { null }, scope).maps.first { it.size == 2 }
        assertEquals(setOf(saved.id, again.id), reopened.map { it.id }.toSet())
        assertTrue(File(reopened[0].drawing.images.single().file).isFile)
    }

    private val pinFile get() = Memory("поле.kml", kml("<Placemark><Point><coordinates>30,60</coordinates></Point></Placemark>").toByteArray())
    private val move = MapMove(scale = 1.5, turn = 30.0, dx = 0.01, dy = -0.02)

    /** Что прочитает приложение после перезапуска. Очередь к диску одна, поэтому все изменения уже записаны. */
    private suspend fun reopened(): MyMap = FileMaps(folder, { null }, scope, disk).maps.first { it.isNotEmpty() }.single()

    @Test
    fun `new map lies as in its file`() = runBlocking {
        val map = assertNotNull(maps.add(pinFile))
        assertTrue(map.canMove)
        assertNull(map.move)
        assertEquals(map.original, map.drawing)
        assertEquals(1f, map.opacity)
    }

    @Test
    fun `moved map returns to its original place`() = runBlocking {
        val added = assertNotNull(maps.add(pinFile))
        val source = File(folder, "${added.id}/source.kml").readBytes()
        maps.move(added.id, move)
        val moved = reopened()
        assertEquals(move, moved.move)
        assertEquals(added.drawing, moved.original)
        assertEquals(move.applyTo(added.drawing), moved.drawing)
        assertContentEquals(source, File(folder, "${added.id}/source.kml").readBytes())
        assertContentEquals(source, File(assertNotNull(maps.sourceOf(added.id))).readBytes())

        maps.move(added.id, null)
        assertEquals(added.drawing, reopened().drawing)
    }

    @Test
    fun `opacity is remembered and stays in range`() = runBlocking {
        val added = assertNotNull(maps.add(pinFile))
        // Бегунок присылает много значений подряд, на диске должно остаться последнее.
        (0..100).forEach { maps.setOpacity(added.id, it / 100f) }
        maps.setOpacity(added.id, 0.4f)
        val reopened = reopened()
        assertEquals(0.4f, reopened.opacity)
        assertEquals(added.drawing, reopened.drawing)
        maps.setOpacity(added.id, 7f)
        assertEquals(1f, maps.maps.first { it.single().opacity != 0.4f }.single().opacity)
    }

    @Test
    fun `maps saved by older versions still open`() = runBlocking {
        File(folder, "old").mkdirs()
        File(folder, "old/map.json").writeText(
            """{"name":"старая.kmz","addedAt":5,"shown":true,"source":"source.kmz",
            "drawing":{"pins":[{"place":{"lat":60.0,"lon":30.0},"title":"Штаб"}]}}""",
        )
        val map = FileMaps(folder, { null }, scope).maps.first { it.isNotEmpty() }.single()
        assertEquals(Pin(Place(60.0, 30.0), "Штаб"), map.drawing.pins.single())
        assertNull(map.move)
        assertEquals(1f, map.opacity)
    }

    @Test
    fun `fingerprint is of the source file and is counted for old maps too`() = runBlocking {
        val added = assertNotNull(maps.add(pinFile))
        val expected = MessageDigest.getInstance("SHA-256").digest(File(folder, "${added.id}/source.kml").readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(expected, added.fingerprint)

        val card = File(folder, "${added.id}/map.json")
        card.writeText(card.readText().replace(""","fingerprint":"$expected"""", ""))
        assertFalse(expected in card.readText())
        // Карта без файла не должна мешать остальным.
        File(folder, "broken").mkdirs()
        File(folder, "broken/map.json").writeText("""{"name":"а","addedAt":5,"shown":true,"source":"source.kmz","drawing":{}}""")
        val again = FileMaps(folder, { null }, scope, disk)
        assertEquals(setOf(expected), again.fingerprints.first { it != null })
        assertEquals(expected, again.maps.first { all -> all.any { it.fingerprint != null } }.first { it.id == added.id }.fingerprint)
    }

    @Test
    fun `map follows the server until the player changes it`() = runBlocking {
        val map = assertNotNull(maps.receive(pinFile, move, 0.5f, follows = true))
        val print = assertNotNull(map.fingerprint)
        assertEquals(move to 0.5f, map.move to map.opacity)
        val next = move.copy(turn = 45.0)
        maps.follow(print, next, 0.7f)
        assertEquals(next to 0.7f, reopened().let { it.move to it.opacity })

        // То же самое значение картой игрока её не делает, глаз тоже.
        maps.move(map.id, next)
        maps.show(map.id, false)
        maps.follow(print, null, 1f)
        assertNull(reopened().move)

        maps.setOpacity(map.id, 0.3f)
        maps.follow(print, move, 1f)
        assertEquals(null to 0.3f, reopened().let { it.move to it.opacity })
    }

    @Test
    fun `ready tiles stay where they are`() = runBlocking {
        val maps = FileMaps(folder, { TileFile(it.path, 1, 5, Bounds(59.0, 29.0, 61.0, 31.0)) }, scope)
        val map = assertNotNull(maps.add(Memory("поле.mbtiles", "SQLite format 3".toByteArray())))
        assertFalse(map.canMove)
        maps.move(map.id, move)
        maps.setOpacity(map.id, 0.5f)
        val after = maps.maps.first { it.single().opacity == 0.5f }.single()
        assertNull(after.move)
        assertEquals(map.drawing, after.drawing)
    }

    @Test
    fun `strange files are refused with a reason`() = runBlocking {
        assertNull(maps.add(Memory("карта.rmap", "что-то своё".toByteArray())))
        assertEquals(Adding.Failed("карта.rmap", AddingFailure.UnknownFormat), maps.adding.value)
        maps.add(Memory("пусто.kml", kml("").toByteArray()))
        assertEquals(Adding.Failed("пусто.kml", AddingFailure.Empty), maps.adding.value)
        maps.add(Memory("битый.kmz", "PK испорчено".toByteArray()))
        assertEquals(Adding.Failed("битый.kmz", AddingFailure.Broken), maps.adding.value)
        assertTrue(maps.maps.value.isEmpty())
        assertEquals(emptyList(), folder.listFiles().orEmpty().toList())
    }
}
