package app.meshmap.feature.maps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size as PixelSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.PercentSlider
import app.meshmap.design.Radius
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.isLandscape
import app.meshmap.design.mapShadow
import app.meshmap.files.rememberPicture
import app.meshmap.geo.Bounds
import app.meshmap.geo.Mercator
import app.meshmap.geo.Viewport
import app.meshmap.map.Follow
import app.meshmap.map.LayersSheet
import app.meshmap.map.MapBackButton
import app.meshmap.map.MapCamera
import app.meshmap.map.MapIconButton
import app.meshmap.map.MapScene
import app.meshmap.map.MapSurface
import app.meshmap.map.RoundButton
import app.meshmap.map.ZoomButtons
import app.meshmap.map.rememberGrid
import kotlin.math.roundToInt

/** Доли экрана. Углы не должны попадать под кнопки масштаба. */
private const val FRAME_WIDTH = 0.6f
private const val FRAME_HEIGHT = 0.44f

/** Запас с каждой стороны вокруг своей карты, доля её размера. В горизонтальном виде кнопки занимают больше высоты. */
private const val MARGIN = 0.15
private const val WIDE_MARGIN = 0.35

/** В горизонтальном виде ползунок занимает место слева от кнопок масштаба. */
private const val SLIDER_WIDTH = 0.4f

/** Ставим картинку на карту: находим место, кладём, двигаем, тянем за углы и поворачиваем. */
@Composable
public fun PlacePictureScreen(model: MapsViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val draft by model.draft.collectAsStateWithLifecycle()
    val picture = rememberPicture(draft?.file, maxSide = 2_048)
    val camera = remember { MapCamera(Follow.Off, start = model.startView) }
    PlacingScreen(model, remember(picture) { picture?.framed() }, camera, onDone, onBack)
}

/** Подгоняем карту, которая уже есть. Сначала её выбирает [MapsViewModel.startMoving]. */
@Composable
public fun MoveMapScreen(model: MapsViewModel, onBack: () -> Unit) {
    val moving = remember { model.moving }
    if (moving == null) {
        // Приложение закрывали, и выбор пропал.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    DisposableEffect(Unit) { onDispose(model::stopMoving) }
    val margin = if (isLandscape()) WIDE_MARGIN else MARGIN
    val camera = remember { MapCamera(Follow.Off).apply { moving.map.drawing.bounds?.let { fit(it.withMargin(margin)) } } }
    val framed = rememberFramed(moving.map.original, moving.home)
    PlacingScreen(model, framed, camera, onDone = { model.saveMoving(); onBack() }, onBack, hidden = moving.map.id)
}

/** [hidden]: своя карта, которую рисует сам экран, поэтому в слоях её нет. */
@Composable
private fun PlacingScreen(
    model: MapsViewModel,
    framed: Framed?,
    camera: MapCamera,
    onDone: () -> Unit,
    onBack: () -> Unit,
    hidden: String? = null,
) {
    val all by model.layerChoice.layers.collectAsStateWithLifecycle()
    val layers = remember(all, hidden) { all.without(hidden) }
    var choosing by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val grid = rememberGrid(camera, layers.background, model.coverage)
        MapSurface(
            MapScene(layers.background, grid, layers.drawings, layers.opacities), camera, self = null,
            onTap = {}, onLongPress = { _, _ -> }, modifier = Modifier.fillMaxSize(),
        )
        val view = camera.view
        val aspect = framed?.aspect ?: 1.0
        val frame = with(LocalDensity.current) { frameSize(aspect, maxWidth.toPx() * FRAME_WIDTH, maxHeight.toPx() * FRAME_HEIGHT) }
        val placement = model.placement?.takeIf { view == null || it.isOnScreen(view) }
        if (framed != null && view != null && placement != null) {
            val change = { next: Placement -> model.placement = next }
            PlacedFrame(framed, placement, view, model.opacity, change.takeUnless { choosing })
        } else if (framed != null) {
            DashedFrame(Modifier.align(Alignment.Center).size(with(LocalDensity.current) { DpSize(frame.width.toDp(), frame.height.toDp()) }))
        }

        OverMap {
            if (placement == null) {
                SearchOverMap(model, "Адрес или координаты", { camera.fit(it.bounds) }, onBack, reserve = Size.touch + Space.s)
            } else {
                MapBackButton(onBack)
            }
            MapIconButton(Glyph.Layers, "Слои", { choosing = !choosing }, Modifier.align(Alignment.TopEnd), active = choosing)
            if (choosing) return@OverMap
            ZoomButtons(camera)
            CreditBelow(layers.background)
            if (placement == null) {
                val put = { if (view != null) model.placement = placeAtCenter(view, frame, aspect, model.placement?.turn) }
                MainButton("Положить сюда", put, Glyph.Picture, enabled = framed != null && view != null)
            } else {
                PlacedControls(model, onDone)
            }
        }
        if (choosing) {
            val choice = model.layerChoice
            LayersSheet(layers.background, layers.maps, choice::setBackground, choice::show, onDismiss = { choosing = false })
        }
    }
}

/** «Вернуть», прозрачность и «Готово»: друг над другом или по двум нижним углам. */
@Composable
private fun BoxScope.PlacedControls(model: MapsViewModel, onDone: () -> Unit) {
    val landscape = isLandscape()
    val place = if (landscape) Modifier.align(Alignment.BottomStart).fillMaxWidth(SLIDER_WIDTH) else bottom().padding(bottom = BUTTON_HEIGHT + Space.s)
    Column(place, Arrangement.spacedBy(Space.m)) {
        if (model.moved) RoundButton("Вернуть как в файле", model::moveBack) { Icon(Glyph.Undo) }
        PercentSlider(
            title = "Прозрачность",
            percent = ((1 - model.opacity) * 100).roundToInt(),
            onChange = { model.opacity = 1 - it / 100f },
            modifier = Modifier.mapShadow(RoundedCornerShape(Radius.control)),
        )
    }
    MainButton("Готово", onDone, Glyph.Done)
}

/** Вокруг карты остаётся место, чтобы её углы не оказались под кнопками. */
private fun Bounds.withMargin(share: Double): Bounds {
    val lat = (north - south) * share
    val lon = (east - west) * share
    return Bounds(south - lat, west - lon, north + lat, east + lon)
}

/** Рамка тех же пропорций, что картинка, и целиком на экране. */
private fun frameSize(aspect: Double, maxWidth: Float, maxHeight: Float): PixelSize {
    val width = minOf(maxWidth, (maxHeight * aspect).toFloat())
    return PixelSize(width, (width / aspect).toFloat())
}

/** [turn]: поворот картинки, которую уже ставили. Новая ложится ровно по экрану. */
private fun placeAtCenter(view: Viewport, frame: PixelSize, aspect: Double, turn: Double?) = Placement(
    x = Mercator.x(view.center.lon),
    y = Mercator.y(view.center.lat),
    width = frame.width / view.worldSize,
    aspect = aspect,
    turn = turn ?: view.bearing.mod(360.0),
)

private fun Placement.isOnScreen(view: Viewport): Boolean {
    val points = corners.map(view::toScreen)
    return points.maxOf { it.x } > 0 && points.minOf { it.x } < view.width && points.maxOf { it.y } > 0 && points.minOf { it.y } < view.height
}
