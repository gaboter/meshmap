package app.meshmap.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Place
import app.meshmap.geo.ScreenPoint

/** Касания карта получает сразу и мимо Compose, поэтому край экрана жестам телефона уступает она сама. */
private val Touches = UIKitInteropProperties(
    interactionMode = UIKitInteropInteractionMode.NonCooperative,
    isNativeAccessibilityEnabled = false,
)

@Composable
public actual fun MapSurface(
    scene: MapScene,
    camera: MapCamera,
    self: MapSelf?,
    onTap: (List<MapTarget>) -> Unit,
    onLongPress: (Place, Offset) -> Unit,
    modifier: Modifier,
) {
    val loaded = rememberLoadedMap(camera)
    val ready = loaded.ready
    val layers = loaded.layers
    val density = LocalDensity.current.density
    val images = rememberMapImages()
    val colors = MeshmapTheme.colors
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnLongPress by rememberUpdatedState(onLongPress)

    val arrow = remember { MyArrow() }
    val me = scene.units.find { it.isMe }
    val carried = me?.takeIf { self != null && images.ready && camera.carriesMe }

    Box(modifier) {
        UIKitView(factory = { loaded.board.view }, modifier = Modifier.fillMaxSize(), properties = Touches)
        if (carried != null) CarriedMe(carried, images, arrow, camera, Modifier.align(Alignment.Center))
    }

    DisposableEffect(loaded, ready, density) {
        if (!ready) return@DisposableEffect onDispose {}
        val screen = object : LoadedMap.Screen {
            override val driver = CameraDriver(loaded.board, camera, density)

            override fun onTap(at: ScreenPoint) {
                currentOnTap(loaded.layers?.targetsAt(at.toPixels(), loaded.board.viewport(density)).orEmpty())
            }

            override fun onLongPress(at: ScreenPoint) {
                val pixels = at.toPixels()
                currentOnLongPress(loaded.board.viewport(density).toPlace(pixels), Offset(pixels.x.toFloat(), pixels.y.toFloat()))
            }

            private fun ScreenPoint.toPixels() = ScreenPoint(x * density, y * density)
        }
        loaded.screen = screen
        onDispose {
            if (loaded.screen === screen) loaded.screen = null
            screen.driver.release()
        }
    }
    LaunchedEffect(loaded, colors) { loaded.paint(colors) }
    // Слои берём у самой карты: после смены темы прежние уже недействительны, а новые ещё не готовы.
    LaunchedEffect(layers, scene, images) {
        if (images.ready) {
            loaded.layers?.show(scene, images, density)
            loaded.layers?.turnOthers()
        }
    }
    LaunchedEffect(arrow, self?.heading) { self?.let { arrow.follow(it.heading) } }
    LaunchedEffect(layers, carried) {
        if (carried == null) snapshotFlow { arrow.degrees }.collect { loaded.layers?.turnMe(it) }
    }
    LaunchedEffect(layers, carried != null) { loaded.layers?.hideMe(carried != null) }
    // Подписи переставляем не на каждом кадре, а когда бойцы заметно сдвинулись друг относительно друга.
    val step by remember { derivedStateOf { camera.view?.let { (it.zoom * 4).toInt() to (it.bearing / 15).toInt() } } }
    LaunchedEffect(layers, scene, images, step) {
        if (images.ready) camera.view?.let { loaded.layers?.placeLabels(it) }
    }
    // Отдельно от самих карт: бегунок видимости не должен заново читать картинки.
    LaunchedEffect(layers, scene.opacities) { loaded.layers?.fadeDrawings(scene.opacities) }
    LaunchedEffect(layers, scene.drawings) { loaded.layers?.showDrawings(scene.drawings) }
    LaunchedEffect(ready, self, camera.follow, camera.held) {
        if (ready) loaded.screen?.driver?.follow(self)
    }
}

/** Карта, которую держит [KeepMap], или своя, которая живёт вместе с экраном. */
@Composable
private fun rememberLoadedMap(camera: MapCamera): LoadedMap {
    val kept = LocalKeptMap.current?.takeIf { it.camera === camera }
    val blank = MeshmapTheme.colors.outside
    val loaded = remember(kept) { kept?.get(blank) ?: LoadedMap(blank) }
    DisposableEffect(loaded) {
        onDispose { if (kept == null) loaded.destroy() }
    }
    return loaded
}
