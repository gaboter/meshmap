package app.meshmap.map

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
import app.meshmap.design.Palette
import app.meshmap.geo.ScreenPoint
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.UIKit.UIColor

internal const val MIN_ZOOM = 0.0

/** Квадрат сетки в десять метров уже шире экрана, ближе смотреть не на что. */
internal const val MAX_ZOOM = 20.0

/** Карта MapLibre вместе со стилем и нашими слоями. [layers] появляются, когда стиль загрузится, до этого виден цвет фона. */
internal class LoadedMap(blank: Color) : MapEvents {

    /** Экран, который сейчас показывает карту. */
    interface Screen {
        val driver: CameraDriver
        fun onTap(at: ScreenPoint)
        fun onLongPress(at: ScreenPoint)
    }

    val board: MapBoard = mapBoards.create(this, MAX_ZOOM)

    /** Карта встала на экран, и у неё есть размер. */
    var ready: Boolean by mutableStateOf(false)
        private set
    var layers: SceneLayers? by mutableStateOf(null)
        private set

    /** Новый экран может появиться раньше, чем уйдёт старый, и тогда карта уже у нового. */
    var screen: Screen? = null

    private var colors: Palette? = null
    private var style: SceneStyle? = null

    init {
        board.view.backgroundColor = blank.toUIColor()
    }

    /** Перекрашивает карту под тему. Стиль грузится заново, поэтому и слои после этого новые. */
    fun paint(colors: Palette) {
        if (colors.night == this.colors?.night) return
        this.colors = colors
        layers?.retire()
        layers = null
        board.view.backgroundColor = colors.outside.toUIColor()
        board.loadStyle(loadSceneStyle(colors).also { style = it }.json)
    }

    override fun onStyleLoaded() {
        layers = SceneLayers(board, style ?: return, colors ?: return)
    }

    override fun onResize() {
        ready = true
        screen?.driver?.report()
    }

    override fun onMove() {
        screen?.driver?.report()
    }

    override fun onDrag() {
        screen?.driver?.movedByHand()
    }

    override fun onTurn() {
        screen?.driver?.movedByHand()
    }

    override fun onPinch(on: Boolean) {
        screen?.driver?.pinch(on)
    }

    override fun onTap(x: Double, y: Double) {
        screen?.onTap(ScreenPoint(x, y))
    }

    override fun onLongPress(x: Double, y: Double) {
        screen?.onLongPress(ScreenPoint(x, y))
    }

    /** Без этого карта осталась бы в памяти навсегда: она держит нас, а мы её. */
    fun destroy() {
        layers?.retire()
        board.close()
    }
}

/** Файлы карты кладёт в приложение задача `:map:prepareIosMap`. */
@OptIn(ExperimentalForeignApi::class)
private fun loadSceneStyle(colors: Palette): SceneStyle {
    val path = "${NSBundle.mainBundle.resourcePath}/map/${if (colors.night) "night" else "day"}/style.json"
    val base = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
    return sceneStyle(
        base = checkNotNull(base) { "В приложении нет стиля карты" },
        gridLine = colors.textMuted.copy(alpha = 0.35f).toArgb().toRgba(),
        gap = colors.outside.toArgb().toRgba(),
    )
}

private fun Color.toUIColor() =
    UIColor(red = red.toDouble(), green = green.toDouble(), blue = blue.toDouble(), alpha = alpha.toDouble())

/** Карта, которая переживает уход со своего экрана. */
internal class KeptMap(val camera: MapCamera) {
    private var loaded: LoadedMap? = null

    fun get(blank: Color): LoadedMap = loaded ?: LoadedMap(blank).also { loaded = it }

    fun release() {
        loaded?.destroy()
        loaded = null
    }
}

internal val LocalKeptMap = staticCompositionLocalOf<KeptMap?> { null }

@Composable
public actual fun KeepMap(camera: MapCamera, content: @Composable () -> Unit) {
    val kept = remember(camera) { KeptMap(camera) }
    DisposableEffect(kept) { onDispose(kept::release) }
    CompositionLocalProvider(LocalKeptMap provides kept, content)
}
