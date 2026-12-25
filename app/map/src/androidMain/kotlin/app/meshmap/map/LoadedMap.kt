package app.meshmap.map

import android.content.Context
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import app.meshmap.design.Palette
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Квадрат сетки в десять метров уже шире экрана, ближе смотреть не на что. */
private const val MAX_ZOOM = 20.0

/** Карта MapLibre вместе со стилем и нашими слоями. [map] и [layers] появляются, когда она загрузится, до этого виден цвет [blank]. */
internal class LoadedMap(context: Context, blank: Color) {
    val view: MapView
    var map: MapLibreMap? by mutableStateOf(null)
        private set
    var layers: SceneLayers? by mutableStateOf(null)
        private set

    private var night: Boolean? = null

    init {
        MapLibre.getInstance(context)
        // TextureView: иначе карта мигает чёрным при переходах между экранами.
        view = MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).foregroundLoadColor(blank.toArgb()))
        view.onCreate(null)
        view.getMapAsync { ready ->
            ready.hideOrnaments()
            map = ready
        }
    }

    /** Перекрашивает карту под тему. Стиль грузится заново, поэтому [layers] на это время пропадают. */
    fun paint(colors: Palette) {
        val map = map ?: return
        if (colors.night == night) return
        night = colors.night
        layers = null
        val style = Style.Builder().fromUri("asset://map/${if (colors.night) "night" else "day"}/style.json")
        map.setStyle(style) { layers = SceneLayers(map, it, view.resources, colors) }
    }

    /** Освобождает карту от прежнего экрана: у неё может быть только один родитель. */
    fun detached(): MapView = view.also { (it.parent as? ViewGroup)?.removeView(it) }

    fun destroy() = view.onDestroy()

    /** Компас не нужен, а авторы карты подписаны своей строкой. */
    private fun MapLibreMap.hideOrnaments() = uiSettings.run {
        setMaxZoomPreference(MAX_ZOOM)
        isCompassEnabled = false
        isLogoEnabled = false
        isAttributionEnabled = false
        isTiltGesturesEnabled = false
    }
}

/** Карта, которая переживает уход со своего экрана. */
internal class KeptMap(val camera: MapCamera, private val context: Context) {
    private var loaded: LoadedMap? = null

    fun get(blank: Color): LoadedMap = loaded ?: LoadedMap(context, blank).also { loaded = it }

    fun release() {
        loaded?.destroy()
        loaded = null
    }
}

internal val LocalKeptMap = staticCompositionLocalOf<KeptMap?> { null }

/** Пока на экране [content], карта с этой [camera] загружается один раз, даже если с неё уходят в настройки. */
@Composable
public fun KeepMap(camera: MapCamera, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val kept = remember(camera) { KeptMap(camera, context) }
    DisposableEffect(kept) { onDispose(kept::release) }
    CompositionLocalProvider(LocalKeptMap provides kept, content)
}
