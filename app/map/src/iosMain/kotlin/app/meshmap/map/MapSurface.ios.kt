package app.meshmap.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import app.meshmap.engine.Place

@Composable
public actual fun MapSurface(
    scene: MapScene,
    camera: MapCamera,
    self: MapSelf?,
    onTap: (List<MapTarget>) -> Unit,
    onLongPress: (Place, Offset) -> Unit,
    modifier: Modifier,
): Unit = TODO()

@Composable
public actual fun KeepMap(camera: MapCamera, content: @Composable () -> Unit): Unit = TODO()
