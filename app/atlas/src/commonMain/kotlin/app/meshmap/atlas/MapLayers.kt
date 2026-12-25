package app.meshmap.atlas

import androidx.compose.runtime.Immutable
import app.meshmap.geo.Drawing
import app.meshmap.geo.TileSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Что видно на карте отдельного экрана. */
@Immutable
public data class MapLayers(
    /** `null`: фон выключен, только сетка. */
    val background: TileSource? = TileSource.Map,
    /** Свои карты, новые сверху. [MyMap.shown] здесь значит «видна на этом экране», а не в игре. */
    val maps: List<MyMap> = emptyList(),
) {
    private val shown = maps.filter { it.shown }.asReversed()

    /** Включённые карты, нижние первыми. */
    val drawings: List<Drawing> = shown.map { it.drawing }

    /** Их видимость, та же, что в игре. */
    val opacities: Map<Drawing, Float> = shown.associate { it.drawing to it.opacity }

    /** Те же слои без одной карты: её экран рисует сам. */
    public fun without(id: String?): MapLayers = copy(maps = maps.filter { it.id != id })
}

/** Что игрок переключил. Чего он не трогал, то остаётся как в игре. */
internal data class LayerChanges(val background: Background? = null, val maps: Map<String, Boolean> = emptyMap()) {

    /** Обёртка отличает «фон выключили» от «фон не трогали». */
    data class Background(val source: TileSource?)

    fun applyTo(gameBackground: TileSource?, all: List<MyMap>) = MapLayers(
        background = if (background == null) gameBackground else background.source,
        maps = all.map { it.copy(shown = maps[it.id] ?: it.shown) },
    )
}

/** Выбор слоёв на отдельном экране. Начинается с того, что видно в игре, и саму игру не меняет. */
public class LayerChoice(gameBackground: Flow<TileSource?>, myMaps: Flow<List<MyMap>>, scope: CoroutineScope) {

    private val changes = MutableStateFlow(LayerChanges())

    public val layers: StateFlow<MapLayers> =
        combine(gameBackground, myMaps, changes) { background, maps, changes -> changes.applyTo(background, maps) }
            .stateIn(scope, SharingStarted.Eagerly, MapLayers())

    /** `null`: без фона. */
    public fun setBackground(source: TileSource?): Unit =
        changes.update { it.copy(background = LayerChanges.Background(source)) }

    public fun show(map: MyMap, on: Boolean): Unit = changes.update { it.copy(maps = it.maps + (map.id to on)) }

    /** Снова как в игре. */
    public fun reset() {
        changes.value = LayerChanges()
    }
}
