package app.meshmap.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import app.meshmap.engine.Place

/** Куда вести карту, пока включено слежение. */
public data class MapSelf(val place: Place, val heading: Double?)

/**
 * Карта. Остальное приложение не знает, какая библиотека внутри.
 *
 * [onTap] получает всё, что оказалось под пальцем, или пустой список.
 */
@Composable
public expect fun MapSurface(
    scene: MapScene,
    camera: MapCamera,
    self: MapSelf?,
    onTap: (List<MapTarget>) -> Unit,
    onLongPress: (Place, Offset) -> Unit,
    modifier: Modifier = Modifier,
)
