package app.meshmap.atlas

import app.meshmap.geo.Bounds
import app.meshmap.geo.TileId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class RegionLoaderTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shelf = FakeShelf()
    private val server = FakeTiles()
    private val settings = object : TileSettings {
        override var saveViewed = true
    }
    private val loader by lazy { RegionLoader(shelf, server, settings, scope) }

    /** Крошечная: по одной плитке на каждом масштабе. */
    private val field = Bounds(60.001, 30.001, 60.002, 30.002)
    private val count = Layer.Map.zooms.count() + Layer.Contours.zooms.count()

    @AfterTest
    fun cleanUp() = scope.cancel()

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(20_000) { block() } }

    private suspend fun region(isRight: (OfflineRegion) -> Boolean) = loader.regions.first { all -> all.any(isRight) }.single()

    @Test
    fun `region is loaded tile by tile and refreshed`() = test {
        loader.download("Поле", field)
        val ready = region { it.state == RegionState.Ready }
        assertEquals("Поле" to count * 10L, ready.name to ready.bytes)
        assertEquals(count, server.asked.value.size)
        assertEquals(count, server.asked.value.toSet().size)

        loader.refresh(ready.id)
        server.asked.first { it.size == count * 2 }
        region { it.state == RegionState.Ready }
    }

    @Test
    fun `region added while the list is being read is not lost`() = test {
        val seen = MutableStateFlow(false)
        val slow = object : TileShelf by shelf {
            private val first = MutableStateFlow(true)

            /** Первое чтение прочло пустой список и отдаёт его, когда область уже добавлена. */
            override fun regions(): List<StoredRegion> = shelf.regions().also {
                if (first.compareAndSet(true, false)) {
                    seen.value = true
                    runBlocking {
                        withTimeoutOrNull(5_000) { shelf.added.first { it } }
                        delay(100)
                    }
                }
            }
        }
        val loader = RegionLoader(slow, server, settings, scope)
        seen.first { it }
        loader.download("Поле", field)
        loader.regions.first { all -> all.any { it.state == RegionState.Ready } }
    }

    @Test
    fun `cancelled region disappears`() = test {
        server.pause.value = true
        loader.download("Поле", field)
        val region = region { true }
        server.asked.first { it.isNotEmpty() }
        loader.cancel(region.id)
        loader.regions.first { it.isEmpty() }
        server.pause.value = false
    }

    @Test
    fun `full phone stops the loading until there is room`() = test {
        shelf.room.value = 5
        loader.download("Поле", field)
        val stopped = region { it.state == RegionState.NoSpace }
        assertTrue(shelf.tiles.value.size < count)
        shelf.room.value = 1_000
        loader.delete(stopped.id)
        loader.download("Поле", field)
        region { it.state == RegionState.Ready }
    }

    @Test
    fun `choice to keep viewed tiles is remembered`() = test {
        assertTrue(loader.viewed.value.saving && server.saveViewed)
        loader.saveViewed(false)
        assertTrue(!loader.viewed.value.saving && !server.saveViewed && !settings.saveViewed)
    }
}

private class FakeTiles : TileServer {
    override var saveViewed = false
    val asked = MutableStateFlow(emptyList<Pair<Layer, TileId>>())
    val pause = MutableStateFlow(false)

    override suspend fun download(layer: Layer, tile: TileId): ByteArray {
        asked.update { it + (layer to tile) }
        pause.first { !it }
        return ByteArray(10)
    }

    override fun averageSize(bounds: Bounds): Long? = null
}

private class FakeShelf : TileShelf {
    val tiles = MutableStateFlow(emptyMap<Pair<Layer, TileId>, Long>())
    val room = MutableStateFlow(1_000)
    private val stored = MutableStateFlow(emptyList<StoredRegion>())

    override fun write(layer: Layer, tile: TileId, data: ByteArray, now: Long, viewed: Boolean): Int {
        if (tiles.value.size >= room.value) throw NoRoomForTiles()
        tiles.update { it + (layer to tile to now) }
        return data.size
    }

    override fun claim(layer: Layer, tile: TileId, since: Long): Int? = tiles.value[layer to tile]?.takeIf { it >= since }?.let { 10 }
    override fun viewedBytes() = 0L
    override fun clearViewed() = Unit
    override fun regions() = stored.value

    /** Номера, как и в настоящей базе, не повторяются. */
    private val lastId = MutableStateFlow(0L)
    val added = MutableStateFlow(false)

    override fun addRegion(name: String, bounds: Bounds, now: Long) {
        val id = lastId.updateAndGet { it + 1 }
        stored.update { listOf(StoredRegion(id, name, bounds, now, null, 0)) + it }
        added.value = true
    }

    // Часы за тест могли не сдвинуться, поэтому обновление начинается чуть позже.
    override fun restartRegion(id: Long, now: Long) = change(id) { StoredRegion(id, it.name, it.bounds, now + 1, it.savedAt?.coerceAtMost(now), it.bytes) }
    override fun cancelRefresh(id: Long) = change(id) { StoredRegion(id, it.name, it.bounds, checkNotNull(it.savedAt), it.savedAt, it.bytes) }
    override fun finishRegion(id: Long, bytes: Long, now: Long) = change(id) { StoredRegion(id, it.name, it.bounds, it.startedAt, maxOf(now, it.startedAt), bytes) }
    override fun deleteRegion(id: Long) = stored.update { all -> all.filter { it.id != id } }

    private fun change(id: Long, edit: (StoredRegion) -> StoredRegion) = stored.update { all -> all.map { if (it.id == id) edit(it) else it } }
}
