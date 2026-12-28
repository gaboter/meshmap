package app.meshmap.atlas

import android.content.Context
import android.database.sqlite.SQLiteFullException
import app.meshmap.geo.Bounds
import app.meshmap.geo.Coverage
import app.meshmap.geo.TileId
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Call

/** Офлайн-карты. Области качаются по одной и не торопясь: сервер бесплатный, один на всех. */
public class TileLibrary(context: Context, private val scope: CoroutineScope, version: String) : OfflineMaps {

    private val store = TileStore(context)
    private val network = TileNetwork(store, File(context.cacheDir, "tiles"), "meshmap/$version")
    private val settings = context.getSharedPreferences("tiles", Context.MODE_PRIVATE)
    private val states = MutableStateFlow<Map<Long, RegionState>>(emptyMap())
    private val stored = MutableStateFlow<List<StoredRegion>>(emptyList())
    private val wakeUp = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Через него ходит в интернет сама карта. */
    public val client: Call.Factory get() = network.client
    public val coverage: Coverage get() = network

    override val viewed: MutableStateFlow<ViewedTiles> = MutableStateFlow(ViewedTiles(settings.getBoolean(SAVE_VIEWED, false), 0))

    override val regions: StateFlow<List<OfflineRegion>> = combine(stored, states) { regions, states ->
        regions.map { region ->
            val state = if (region.isReady) RegionState.Ready else states[region.id] ?: RegionState.Loading(0f, 0, region.bounds.size())
            OfflineRegion(region.id, region.name, region.bounds, region.savedAt ?: region.startedAt, region.bytes, state)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        network.saveViewed = viewed.value.saving
        scope.launch(Dispatchers.IO) {
            reload()
            countViewed()
            while (true) {
                val next = stored.value.lastOrNull { !it.isReady && states.value[it.id] !is RegionState.NoSpace }
                if (next == null) wakeUp.first() else load(next)
            }
        }
    }

    override fun sizeOf(bounds: Bounds): RegionSize = RegionSize(bounds.size(), bounds.countRegionTiles() > MAX_REGION_TILES)

    override fun download(name: String, bounds: Bounds): Unit = change { store.addRegion(name, bounds, System.currentTimeMillis()) }

    override fun refresh(id: Long): Unit = change { store.restartRegion(id, System.currentTimeMillis()) }

    override fun cancel(id: Long): Unit = change {
        val region = store.regions().find { it.id == id }
        if (region?.savedAt != null) store.cancelRefresh(id) else store.deleteRegion(id)
    }

    override fun delete(id: Long): Unit = change { store.deleteRegion(id) }

    override fun saveViewed(on: Boolean) {
        network.saveViewed = on
        settings.edit().putBoolean(SAVE_VIEWED, on).apply()
        viewed.update { it.copy(saving = on) }
        scope.launch(Dispatchers.IO) { countViewed() }
    }

    override fun clearViewed() {
        scope.launch(Dispatchers.IO) {
            store.clearViewed()
            countViewed()
        }
    }

    private fun change(action: () -> Unit) {
        scope.launch(Dispatchers.IO) {
            action()
            reload()
            wakeUp.emit(Unit)
        }
    }

    private fun reload() {
        stored.value = store.regions()
        states.update { old -> old.filterKeys { id -> stored.value.any { it.id == id && !it.isReady } } }
    }

    private fun countViewed() = viewed.update { it.copy(bytes = store.viewedBytes()) }

    /** Плитки, которые уже есть, второй раз не качает. Поэтому продолжает с того же места. */
    private suspend fun load(region: StoredRegion) {
        val tiles = listOf(Layer.Map, Layer.Contours).flatMap { layer ->
            layer.zooms.flatMap { zoom -> region.bounds.tiles(zoom).map { layer to it } }
        }
        val next = AtomicInteger()
        val done = AtomicInteger()
        val bytes = AtomicLong()
        fun report(waiting: Boolean) {
            val progress = done.get().toFloat() / tiles.size
            val total = if (progress > ENOUGH_TO_JUDGE) (bytes.get() / progress).toLong() else region.bounds.size()
            val state = if (waiting) RegionState.WaitingForInternet(progress) else RegionState.Loading(progress, bytes.get(), maxOf(total, bytes.get()))
            states.update { it + (region.id to state) }
        }
        fun isWanted() = stored.value.any { it.id == region.id && it.startedAt == region.startedAt }

        try {
            coroutineScope {
                repeat(CONNECTIONS) {
                    launch {
                        while (isWanted()) {
                            val (layer, tile) = tiles.getOrNull(next.getAndIncrement()) ?: break
                            bytes.addAndGet(loadTile(layer, tile, region.startedAt, ::isWanted) { report(waiting = true) }.toLong())
                            done.incrementAndGet()
                            report(waiting = false)
                        }
                    }
                }
            }
        } catch (_: SQLiteFullException) {
            states.update { it + (region.id to RegionState.NoSpace) }
            return
        }
        if (isWanted()) store.finishRegion(region.id, bytes.get(), System.currentTimeMillis())
        reload()
    }

    private suspend fun loadTile(layer: Layer, tile: TileId, since: Long, isWanted: () -> Boolean, onWait: () -> Unit): Int {
        store.claim(layer, tile, since)?.let { return it }
        while (isWanted()) {
            try {
                val data = network.download(layer, tile)
                delay(POLITE_PAUSE_MS)
                return if (data == null) 0 else store.write(layer, tile, data, System.currentTimeMillis(), viewed = false)
            } catch (busy: TileNetwork.ServerBusy) {
                delay(busy.pauseSeconds * 1_000)
            } catch (_: IOException) {
                onWait()
                delay(RETRY_MS)
            }
        }
        return 0
    }

    private fun Bounds.size(): Long = countRegionTiles() * (network.averageSize(this) ?: USUAL_TILE_BYTES)

    private companion object {
        const val SAVE_VIEWED = "save_viewed"
        const val CONNECTIONS = 2
        const val POLITE_PAUSE_MS = 30L
        const val RETRY_MS = 5_000L
        const val USUAL_TILE_BYTES = 30_000L

        /** После такой доли области её полный вес уже можно оценить по скачанному. */
        const val ENOUGH_TO_JUDGE = 0.1f
    }
}
