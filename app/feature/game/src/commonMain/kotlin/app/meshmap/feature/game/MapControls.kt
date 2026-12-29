package app.meshmap.feature.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as Extent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMap
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Notice
import app.meshmap.design.Sign
import app.meshmap.design.Size
import app.meshmap.design.VitalsIcon
import app.meshmap.design.isLandscape
import app.meshmap.engine.Player
import app.meshmap.engine.Vitals
import app.meshmap.map.FloatingButton
import app.meshmap.map.Follow
import app.meshmap.map.MapCamera
import app.meshmap.map.MapCredit
import app.meshmap.map.RoundButton
import app.meshmap.map.downloadNote
import app.meshmap.server.ServerStatus
import kotlinx.coroutines.flow.StateFlow

/** Кнопки поверх карты. Когда открыта шторка, от них остаётся только плашка: [sheetOpen]. */
@Composable
internal fun MapControls(
    state: GameState,
    server: StateFlow<ServerStatus?>,
    onRetryServer: () -> Unit,
    incoming: StateFlow<List<IncomingMap>>,
    onMyMaps: () -> Unit,
    message: String?,
    camera: MapCamera,
    gridSide: Int?,
    sheetOpen: Boolean,
    nearbyOpen: Boolean,
    onNearby: () -> Unit,
    onUnit: (Player) -> Unit,
    onVitals: (Vitals) -> Unit,
    onSettings: () -> Unit,
    onScan: () -> Unit,
    onCreate: () -> Unit,
) {
    val landscape = isLandscape()
    val downloads = incoming.collectAsStateWithLifecycle().value.filter { it.downloadNote != null }
    ControlsArea(state.settings.scale) { area, screen ->
        var plate by remember(screen) { mutableStateOf(state.platePrediction) }
        val places = remember(area, landscape, plate, state.buttons, state.game?.solo, state.settings) {
            arrange(usualPlaces(state.controls(plate), area, landscape), state.settings.places.of(landscape), area)
        }
        if (!sheetOpen) {
            (places - MapControl.Plate).forEach { (control, place) ->
                if (control != MapControl.North || camera.turned) ControlButton(control, state, camera, onVitals, onSettings, Modifier.place(place))
            }
            MapCredit(state.settings.background, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
            if (message != null) {
                Box(Modifier.messagePlace(area, places.values, landscape)) { AtInterfaceSize(state.settings.scale) { Notice(message) } }
            }
        }
        val room = plateRoom(places.getValue(MapControl.Plate), places.mapNotNull { (control, place) -> place.takeIf { control.isMain } }, area)
        AtInterfaceSize(state.settings.scale) {
            StatusPlate(
                state, server, onRetryServer, downloads, onMyMaps, gridSide, nearbyOpen, onNearby, onUnit, onScan, onCreate,
                room = room,
                screen = screen,
                twoColumns = landscape,
                onSize = { plate = it },
            )
        }
    }
}

/** Экран без выреза камеры. Внутри размеры считаются в точках экрана: от размера интерфейса они не зависят. */
@Composable
internal fun ControlsArea(scale: Int, content: @Composable BoxScope.(area: Rect, screen: Density) -> Unit) {
    val density = LocalDensity.current
    val screen = remember(density, scale) { Density(density.density * 100 / scale, density.fontScale) }
    CompositionLocalProvider(LocalDensity provides screen) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // maxWidth здесь нельзя: сразу после смены размера интерфейса он бывает посчитан по прежнему.
            val area = remember(constraints, screen) { Rect(Offset.Zero, IntSize(constraints.maxWidth, constraints.maxHeight).onScreen(screen)) }
            content(area, screen)
        }
    }
}

/** Внутри [ControlsArea] возвращает размер интерфейса, который выбрал игрок. */
@Composable
internal fun AtInterfaceSize(scale: Int, content: @Composable () -> Unit) {
    val screen = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(screen.density * scale / 100, screen.fontScale), content)
}

internal fun Modifier.place(place: Rect): Modifier = offset(place.left.dp, place.top.dp).size(place.width.dp, place.height.dp)

/** То же место, но для содержимого, которое растёт вместе с размером интерфейса. */
internal fun Modifier.placeOn(screen: Density, place: Rect): Modifier = layout { measurable, constraints ->
    val content = with(screen) { measurable.measure(Constraints.fixed(place.width.dp.roundToPx(), place.height.dp.roundToPx())) }
    layout(constraints.maxWidth, constraints.maxHeight) {
        with(screen) { content.place(place.left.dp.roundToPx(), place.top.dp.roundToPx()) }
    }
}

/** Какие кнопки сейчас есть на карте. */
internal fun GameState.controls(plate: Extent) = ControlSet(
    states = if (game?.solo == true) emptyList() else buttons.map { it.id },
    zoom = settings.showZoomButtons,
    plate = plate,
    scale = settings.scale / 100f,
)

/** Размер свёрнутой плашки, пока её не измерили. */
internal val GameState.platePrediction: Extent get() = Extent(90f, 40f) * (settings.scale / 100f)

internal fun IntSize.onScreen(screen: Density) = Extent(width / screen.density, height / screen.density)

/** Раскрытая плашка обходит эти кнопки, а «+», «−» и север закрывает. */
private val MapControl.isMain get() = this is MapControl.State || this == MapControl.Follow || this == MapControl.Settings

@Composable
internal fun ControlButton(
    control: MapControl,
    state: GameState,
    camera: MapCamera,
    onVitals: (Vitals) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier,
) {
    val colors = MeshmapTheme.colors
    val scale = state.settings.scale / 100f
    when (control) {
        MapControl.Plate -> Unit
        MapControl.Follow -> FloatingButton("Где я", camera::nextFollow, modifier) {
            val glyph = if (camera.follow == Follow.Heading) Glyph.Heading else Glyph.Locate
            Icon(glyph, Size.iconMain, if (camera.follow == Follow.Off) colors.text else colors.accent)
        }
        MapControl.Settings -> FloatingButton("Настройки", onSettings, modifier) { Icon(Glyph.Settings, Size.iconMain * scale) }
        MapControl.North -> RoundButton("Север вверх", camera::turnNorth, modifier) {
            Box(Modifier.graphicsLayer { rotationZ = -(camera.view?.bearing ?: 0.0).toFloat() }) { Icon(Sign.North, Size.icon * scale) }
        }
        MapControl.ZoomIn -> RoundButton("Ближе", camera::zoomIn, modifier) { Icon(Glyph.Plus, Size.icon * scale) }
        MapControl.ZoomOut -> RoundButton("Дальше", camera::zoomOut, modifier) { Icon(Glyph.Minus, Size.icon * scale) }
        is MapControl.State -> state.buttons.find { it.id == control.id }?.let { vitals ->
            val selected = state.game?.self?.vitals?.id == vitals.id
            // Когда кнопки «Жив» нет, состояние снимает второе нажатие.
            val next = if (selected && state.buttons.none { it.isAlive }) Vitals.Alive else vitals
            FloatingButton(vitals.title, { onVitals(next) }, modifier, active = selected) {
                VitalsIcon(vitals, Size.iconMain)
            }
        }
    }
}

/** Снизу над кнопками, а в горизонтальном виде сверху. Если там стоит кнопка, рядом с ней. */
private fun Modifier.messagePlace(area: Rect, taken: Collection<Rect>, landscape: Boolean) = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(maxWidth = constraints.maxWidth - (2 * GAP).dp.roundToPx(), minWidth = 0, minHeight = 0))
    val size = IntSize(content.width, content.height).onScreen(this)
    val y = if (landscape) area.top + 2 * GAP else area.bottom - MESSAGE_BOTTOM - size.height
    val place = nearestFree(Rect(Offset(area.center.x - size.width / 2, y), size), taken, area)
    layout(constraints.maxWidth, constraints.maxHeight) { content.place(place.left.dp.roundToPx(), place.top.dp.roundToPx()) }
}

private const val MESSAGE_BOTTOM = 185f
