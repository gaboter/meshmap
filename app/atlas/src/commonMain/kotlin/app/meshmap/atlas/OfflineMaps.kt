package app.meshmap.atlas

import androidx.compose.runtime.Immutable
import app.meshmap.geo.Bounds
import app.meshmap.geo.TileSource
import kotlinx.coroutines.flow.StateFlow

/** Область карты, сохранённая в телефон. */
@Immutable
public data class OfflineRegion(
    val id: Long,
    val name: String,
    val bounds: Bounds,
    val savedAt: Long,
    val bytes: Long,
    val state: RegionState,
)

public sealed interface RegionState {
    public data object Ready : RegionState

    /** [total] заранее известен только примерно. */
    public data class Loading(val progress: Float, val loaded: Long, val total: Long) : RegionState
    public data class WaitingForInternet(val progress: Float) : RegionState
    public data object NoSpace : RegionState
}

/** Сколько примерно займёт область. */
public data class RegionSize(val bytes: Long, val tooBig: Boolean)

/** Плитки, которые карта сохраняет сама, пока её смотрят. */
public data class ViewedTiles(val saving: Boolean, val bytes: Long)

public interface OfflineMaps {
    public val regions: StateFlow<List<OfflineRegion>>
    public val viewed: StateFlow<ViewedTiles>

    public fun sizeOf(bounds: Bounds): RegionSize
    public fun download(name: String, bounds: Bounds)

    /** Скачать заново: дороги и дома могли измениться. */
    public fun refresh(id: Long)

    /** Прерывает скачивание. Если область обновлялась, остаётся старая. */
    public fun cancel(id: Long)
    public fun delete(id: Long)

    public fun saveViewed(on: Boolean)
    public fun clearViewed()
}

/** Сервер карты бесплатный и просит не выкачивать большие области. */
internal const val MAX_REGION_TILES = 3_000L

internal fun Bounds.countRegionTiles(): Long = (0..TileSource.Map.maxZoom).sumOf(::countTiles)
