package app.meshmap.map

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.meshmap.design.yieldToSystemGestures
import app.meshmap.engine.Event
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Place
import org.maplibre.android.maps.MapLibreMap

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
    val view = loaded.view
    val map = loaded.map
    val layers = loaded.layers
    val images = rememberMapImages()
    val colors = MeshmapTheme.colors
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnLongPress by rememberUpdatedState(onLongPress)

    val arrow = remember { MyArrow() }
    val me = scene.units.find { it.isMe }
    val carried = me?.takeIf { self != null && images.ready && camera.carriesMe }

    Box(modifier) {
        AndroidView({ loaded.detached() }, Modifier.fillMaxSize().yieldToSystemGestures())
        if (carried != null) CarriedMe(carried, images, arrow, camera, Modifier.align(Alignment.Center))
    }

    DisposableEffect(map) {
        if (map == null) return@DisposableEffect onDispose {}
        val driver = CameraDriver(map, camera, view.resources.displayMetrics.density)
        val onClick = MapLibreMap.OnMapClickListener { point ->
            currentOnTap(loaded.layers?.targetsAt(point).orEmpty())
            true
        }
        val onLongClick = MapLibreMap.OnMapLongClickListener { point ->
            val screen = map.projection.toScreenLocation(point)
            currentOnLongPress(Place(point.latitude, point.longitude), Offset(screen.x, screen.y))
            true
        }
        val onResize = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> driver.report() }
        map.addOnMapClickListener(onClick)
        map.addOnMapLongClickListener(onLongClick)
        view.addOnLayoutChangeListener(onResize)
        onDispose {
            map.removeOnMapClickListener(onClick)
            map.removeOnMapLongClickListener(onLongClick)
            view.removeOnLayoutChangeListener(onResize)
            driver.release()
        }
    }
    LaunchedEffect(map, colors) { loaded.paint(colors) }
    // Слои берём у самой карты: после смены темы прежние уже недействительны, а новые ещё не готовы.
    LaunchedEffect(layers, scene, images) {
        if (images.ready) {
            loaded.layers?.show(scene, images)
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
    LaunchedEffect(map, self, camera.follow, camera.held) {
        map?.let { camera.actions as? CameraDriver }?.follow(self)
    }
}

/** Карта, которую держит [KeepMap], или своя, которая живёт вместе с экраном. */
@Composable
private fun rememberLoadedMap(camera: MapCamera): LoadedMap {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val kept = LocalKeptMap.current?.takeIf { it.camera === camera }
    val blank = MeshmapTheme.colors.outside
    val loaded = remember(kept) { kept?.get(blank) ?: LoadedMap(context, blank) }
    val view = loaded.view
    DisposableEffect(lifecycle, loaded) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        // Наблюдатель сразу получает все пройденные события, поэтому карта догоняет экран сама.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            if (kept == null) loaded.destroy()
        }
    }
    return loaded
}
