package app.meshmap.atlas

import androidx.sqlite.driver.NativeSQLiteDriver
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class SqliteTilesTest {
    private val folder = temporaryFolder()
    private val store = SqliteTiles(NativeSQLiteDriver(), folder / "tiles.db")
    private val data = ByteArray(5_000) { (it % 7).toByte() }
    private val tile = TileId(3, 4, 2)

    @AfterTest
    fun cleanUp() = folder.remove()

    @Test
    fun `tile is kept packed and survives a restart`() {
        assertNull(store.read(Layer.Map, tile))
        val size = store.write(Layer.Map, tile, data, now = 10, viewed = false)
        assertTrue(size < data.size)
        assertContentEquals(data, store.read(Layer.Map, tile))
        assertNull(store.read(Layer.Satellite, tile))
        assertContentEquals(data, SqliteTiles(NativeSQLiteDriver(), folder / "tiles.db").read(Layer.Map, tile))
    }

    @Test
    fun `claimed tile is no longer just a viewed one`() {
        val size = store.write(Layer.Map, tile, data, now = 10, viewed = true)
        assertEquals(size.toLong(), store.viewedBytes())
        assertNull(store.claim(Layer.Map, tile, since = 11))
        assertEquals(size, store.claim(Layer.Map, tile, since = 10))
        assertEquals(0, store.viewedBytes())
        store.clearViewed()
        assertNotNull(store.read(Layer.Map, tile))
    }

    @Test
    fun `oldest viewed tiles go first`() {
        repeat(300) { store.write(Layer.Map, TileId(9, it, 0), data, now = it.toLong(), viewed = true) }
        store.trimViewed(store.viewedBytes() - 1)
        assertNull(store.read(Layer.Map, TileId(9, 199, 0)))
        assertNotNull(store.read(Layer.Map, TileId(9, 200, 0)))
    }

    @Test
    fun `deleted region leaves tiles that others need`() {
        val west = Bounds(59.9, 30.0, 60.0, 30.2)
        val east = Bounds(59.9, 30.1, 60.0, 30.3)
        store.addRegion("Запад", west, now = 5)
        store.addRegion("Восток", east, now = 6)
        for (region in listOf(west, east)) region.tiles(12).forEach { store.write(Layer.Map, it, data, now = 7, viewed = false) }
        val (second, first) = store.regions()
        assertEquals(listOf("Запад", "Восток"), listOf(first.name, second.name))
        assertEquals(west, first.bounds)
        assertFalse(first.isReady)

        store.finishRegion(first.id, bytes = 100, now = 8)
        assertTrue(store.regions().last().let { it.isReady && it.bytes == 100L && it.savedAt == 8L })
        store.restartRegion(first.id, now = 9)
        assertFalse(store.regions().last().isReady)
        store.cancelRefresh(first.id)
        assertTrue(store.regions().last().isReady)

        store.deleteRegion(first.id)
        assertEquals("Восток", store.regions().single().name)
        assertTrue(east.tiles(12).all { store.read(Layer.Map, it) != null })
        assertTrue((west.tiles(12) - east.tiles(12).toSet()).all { store.read(Layer.Map, it) == null })
    }

    @Test
    fun `many threads read and write at once`() = runBlocking(Dispatchers.Default) {
        repeat(8) { x ->
            launch {
                repeat(50) { y ->
                    store.write(Layer.Map, TileId(6, x, y), data, now = 1, viewed = true)
                    assertContentEquals(data, store.read(Layer.Map, TileId(6, x, y)))
                }
            }
        }
    }
}
