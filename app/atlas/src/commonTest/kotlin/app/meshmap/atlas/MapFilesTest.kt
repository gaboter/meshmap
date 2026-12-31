package app.meshmap.atlas

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Pin
import app.meshmap.geo.TileFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import okio.Path.Companion.toPath

class MapFilesTest {

    private val folder = temporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val maps = FileMaps(folder, readTiles = { null }, scope, disk)

    @AfterTest
    fun cleanUp() {
        folder.remove()
    }

    private fun kml(body: String) = """<?xml version="1.0"?><kml xmlns:gx="x"><Document><name>Поле</name>$body</Document></kml>"""

    private val pinFile get() = Memory("поле.kml", kml("<Placemark><Point><coordinates>30,60</coordinates></Point></Placemark>").encodeToByteArray())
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
        val source = (folder / added.id / "source.kml").bytes()
        maps.move(added.id, move)
        val moved = reopened()
        assertEquals(move, moved.move)
        assertEquals(added.drawing, moved.original)
        assertEquals(move.applyTo(added.drawing), moved.drawing)
        assertContentEquals(source, (folder / added.id / "source.kml").bytes())
        assertContentEquals(source, assertNotNull(maps.sourceOf(added.id)).toPath().bytes())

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
        (folder / "old").makeFolder()
        (folder / "old" / "map.json").put(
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
        val expected = (folder / added.id / "source.kml").bytes().toByteString().sha256().hex()
        assertEquals(expected, added.fingerprint)

        val card = folder / added.id / "map.json"
        card.put(card.text().replace(""","fingerprint":"$expected"""", ""))
        assertFalse(expected in card.text())
        // Карта без файла не должна мешать остальным.
        (folder / "broken").makeFolder()
        (folder / "broken" / "map.json").put("""{"name":"а","addedAt":5,"shown":true,"source":"source.kmz","drawing":{}}""")
        val again = FileMaps(folder, { null }, scope, disk)
        assertEquals(setOf(expected), again.fingerprints.first { it != null })
        assertEquals(expected, again.maps.first { all -> all.any { it.fingerprint != null } }.first { it.id == added.id }.fingerprint)
    }

    @Test
    fun `fingerprints are not known until all maps are read`() = runBlocking {
        val print = assertNotNull(assertNotNull(maps.add(pinFile)).fingerprint)
        repeat(500) {
            assertEquals(setOf(print), FileMaps(folder, { null }, scope, disk).fingerprints.first { it != null })
        }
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
        val maps = FileMaps(folder, { TileFile(it.toString(), 1, 5, Bounds(59.0, 29.0, 61.0, 31.0)) }, scope)
        val map = assertNotNull(maps.add(Memory("поле.mbtiles", "SQLite format 3".encodeToByteArray())))
        assertFalse(map.canMove)
        maps.move(map.id, move)
        maps.setOpacity(map.id, 0.5f)
        val after = maps.maps.first { it.singleOrNull()?.opacity == 0.5f }.single()
        assertNull(after.move)
        assertEquals(map.drawing, after.drawing)
    }

    @Test
    fun `map that cannot be saved still moves on the screen`() = runBlocking {
        val failures = MutableStateFlow(emptyList<Throwable>())
        val noticing = CoroutineScope(Dispatchers.Default + CoroutineExceptionHandler { _, error -> failures.update { it + error } })
        val maps = FileMaps(folder, { null }, noticing, disk)
        val added = assertNotNull(maps.add(pinFile))
        folder.remove()
        maps.move(added.id, move)
        withContext(disk) {}
        assertEquals(move, maps.maps.first { it.singleOrNull()?.move != null }.single().move)
        assertEquals(emptyList(), failures.value)
    }

    @Test
    fun `strange files are refused with a reason`() = runBlocking {
        assertNull(maps.add(Memory("карта.rmap", "что-то своё".encodeToByteArray())))
        assertEquals(Adding.Failed("карта.rmap", AddingFailure.UnknownFormat), maps.adding.value)
        maps.add(Memory("пусто.kml", kml("").encodeToByteArray()))
        assertEquals(Adding.Failed("пусто.kml", AddingFailure.Empty), maps.adding.value)
        maps.add(Memory("битый.kmz", "PK испорчено".encodeToByteArray()))
        assertEquals(Adding.Failed("битый.kmz", AddingFailure.Broken), maps.adding.value)
        assertTrue(maps.maps.value.isEmpty())
        assertEquals(emptyList(), files.list(folder))
    }
}
