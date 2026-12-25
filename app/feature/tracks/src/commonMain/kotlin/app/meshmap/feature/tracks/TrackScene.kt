package app.meshmap.feature.tracks

import androidx.compose.ui.graphics.Color
import app.meshmap.atlas.MapLayers
import app.meshmap.engine.Vitals
import app.meshmap.map.MapScene

/** Трек поверх выбранных слоёв. [playback] `null`, пока точки не прочитаны. */
internal fun buildScene(layers: MapLayers, playback: Playback?, time: Long, color: (Vitals) -> Color) = MapScene(
    background = layers.background,
    drawings = layers.drawings,
    opacities = layers.opacities,
    units = listOfNotNull(playback?.at(time)),
    trails = playback?.trails(time, color).orEmpty(),
)
