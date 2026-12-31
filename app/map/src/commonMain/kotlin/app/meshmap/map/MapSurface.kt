package app.meshmap.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import app.meshmap.engine.Place
import kotlinx.coroutines.flow.StateFlow

/** Где я и куда смотрю. За [heading] карта следит сама: он меняется десятки раз в секунду, и остальному экрану это знать незачем. */
public data class MapSelf(val place: Place, val heading: StateFlow<Double?>)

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

/** Пока на экране [content], карта с этой [camera] загружается один раз, даже если с неё уходят в настройки. */
@Composable
public expect fun KeepMap(camera: MapCamera, content: @Composable () -> Unit)
