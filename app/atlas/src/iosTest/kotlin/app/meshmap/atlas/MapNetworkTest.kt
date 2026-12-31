package app.meshmap.atlas

import androidx.sqlite.driver.NativeSQLiteDriver
import androidx.sqlite.execSQL
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileFile
import app.meshmap.geo.TileId
import app.meshmap.geo.TileSource
import app.meshmap.net.Http
import app.meshmap.net.HttpAnswer
import app.meshmap.net.HttpRequest
import app.meshmap.net.Socket
import app.meshmap.net.SocketListener
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Path
import platform.Foundation.NSURL

class MapNetworkTest {
    private val folder = temporaryFolder()
    private val store = SqliteTiles(NativeSQLiteDriver(), folder / "tiles.db")
    private val network = MapNetwork(
        store, NoInternet, "meshmap/проверка", CoroutineScope(Dispatchers.Default),
        cacheFolder = NSURL.fileURLWithPath((folder / "cache").toString(), isDirectory = true),
    )

    @AfterTest
    fun cleanUp() = folder.remove()

    private fun load(url: String): Pair<Int, ByteArray?> = runBlocking {
        val answer = CompletableDeferred<Pair<Int, ByteArray?>>()
        network.load(url) { code, data -> answer.complete(code to data?.toByteArray()) }
        withTimeout(20_000) { answer.await() }
    }

    private fun mbTiles(name: String, format: String = "png"): Path = (folder / name).also { file ->
        NativeSQLiteDriver().open(file.toString()).use { database ->
            database.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            database.execSQL("INSERT INTO metadata VALUES ('format', '$format'), ('bounds', '29,59,31,61'), ('note', NULL)")
            database.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            database.execSQL("INSERT INTO tiles VALUES (2, 1, 3, x'0102'), (5, 1, 1, x'03')")
        }
    }

    @Test
    fun `addresses of the map are understood`() {
        val tile = assertIs<MapAddress.Tile>(MapAddress.of("https://tiles.versatiles.org/tiles/osm/3/4/2"))
        assertEquals(Layer.Map to TileId(3, 4, 2), tile.layer to tile.tile)
        val picture = assertIs<MapAddress.Picture>(MapAddress.of("http://mbtiles.local/3/4/2?file=%2Fa%20b%2F%D0%BF%2B%26.mbtiles"))
        assertEquals("/a b/п+&.mbtiles" to TileId(3, 4, 2), picture.file to picture.tile)
        for (other in listOf("https://tiles.versatiles.org/style.json", "https://tiles.versatiles.org/tiles/osm/3/4/a", "https://a.b/tiles/osm/3/4/2", "")) {
            assertEquals(MapAddress.Internet, MapAddress.of(other))
        }
    }

    @Test
    fun `stored tile needs no internet`() {
        store.write(Layer.Map, TileId(3, 4, 2), byteArrayOf(1, 2, 3), now = 1, viewed = false)
        val (code, data) = load("https://tiles.versatiles.org/tiles/osm/3/4/2")
        assertEquals(200, code)
        assertContentEquals(byteArrayOf(1, 2, 3), data)
        assertTrue(network.has(TileSource.Map, TileId(3, 4, 2)))
        assertEquals(1, network.changes.value)
    }

    @Test
    fun `foreign tiles are counted from the north`() {
        val file = mbTiles("поле.mbtiles")
        assertEquals(TileFile(file.toString(), 2, 5, Bounds(59.0, 29.0, 61.0, 31.0)), readMbTiles(file))
        val address = file.toString().encodeToByteArray().joinToString("") { "%" + it.toUByte().toString(16).padStart(2, '0') }
        val (code, data) = load("http://mbtiles.local/2/1/0?file=$address")
        assertEquals(200, code)
        assertContentEquals(byteArrayOf(1, 2), data)
        assertEquals(404, load("http://mbtiles.local/2/1/1?file=$address").first)
        assertEquals(404, load("http://mbtiles.local/2/1/1?file=%2Fno.mbtiles").first)
    }

    @Test
    fun `vector and broken files are not maps`() {
        assertNull(readMbTiles(mbTiles("a.mbtiles", format = "pbf")))
        assertNull(readMbTiles((folder / "b.mbtiles").apply { put("SQLite format 3, но не база") }))
        assertNull(readMbTiles(folder / "нет.mbtiles"))
    }

    private object NoInternet : Http {
        override suspend fun <T> send(request: HttpRequest, read: (HttpAnswer) -> T): T = error("Тест в интернет не ходит")
        override fun openSocket(url: String, listener: SocketListener): Socket = error("Тест в интернет не ходит")
    }
}
