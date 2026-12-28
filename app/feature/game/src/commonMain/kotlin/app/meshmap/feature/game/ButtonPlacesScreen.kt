package app.meshmap.feature.game

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as Extent
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.WideButton
import app.meshmap.design.floating
import app.meshmap.design.isLandscape
import app.meshmap.map.MapCredit
import app.meshmap.map.MapScene
import app.meshmap.map.MapSurface
import app.meshmap.map.rememberGrid

/** «Расположение кнопок»: кнопки карты стоят на своих местах, и каждую можно перетащить. */
@Composable
public fun ButtonPlacesScreen(model: GameViewModel, landscape: Boolean, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val device = LocalDeviceControls.current
    DisposableEffect(landscape) {
        device.holdScreen(landscape)
        onDispose { device.holdScreen(null) }
    }
    Box(Modifier.fillMaxSize()) {
        val grid = rememberGrid(model.camera, state.settings.background, model.coverage)
        MapSurface(MapScene(state.settings.background, grid), model.camera, self = null, onTap = {}, onLongPress = { _, _ -> }, Modifier.fillMaxSize())
        // Карта здесь только для вида: сдвинуть её, промахнувшись мимо кнопки, нельзя.
        Box(Modifier.fillMaxSize().pointerInput(Unit) {})
        // Телефон поворачивает экран не сразу.
        if (state.game != null && isLandscape() == landscape) {
            ControlsArea(state.settings.scale) { area, screen ->
                MapCredit(state.settings.background, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
                val work = remember(area, state.buttons, state.settings) {
                    Rearranging(state.controls(state.platePrediction), area, landscape, state.settings.places.of(landscape))
                }
                key(work) {
                    Panel(work, screen, state.settings.scale, onReset = work::reset, onDone = { model.savePlaces(landscape, work.moved); onBack() })
                    Buttons(work, model, state, screen)
                }
            }
        }
    }
}

@Composable
private fun BoxScope.Buttons(work: Rearranging, model: GameViewModel, state: GameState, screen: Density) {
    work.places.forEach { (control, usual) ->
        val taken = work.taken == control
        // Соседи на время перетаскивания стоят, где стояли.
        Box(Modifier.place(if (taken) work.pulled.place else usual)) {
            if (control == MapControl.Plate) {
                AtInterfaceSize(state.settings.scale) {
                    // Место плашки выбрано по прежнему размеру, а нужен настоящий.
                    val natural = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).onSizeChanged { work.plate = it.onScreen(screen) }
                    Counters(state, model.server, gridSide = null, onToggle = {}, natural.floating())
                }
            } else {
                ControlButton(control, state, model.camera, onVitals = {}, onSettings = {}, Modifier.fillMaxSize())
            }
            Frame(taken, round = control == MapControl.ZoomIn || control == MapControl.ZoomOut, Modifier.fillMaxSize().movable(work, control))
        }
    }
    work.pulled.magnet?.takeIf { work.taken != null }?.let { Magnet(it) }
}

private fun Modifier.movable(work: Rearranging, control: MapControl) = pointerInput(work, control) {
    detectDragGestures(
        onDragStart = { work.take(control) },
        onDragEnd = { work.drop(control) },
        onDragCancel = { work.drop(control) },
        onDrag = { change, by ->
            change.consume()
            work.drag(control, by / density)
        },
    )
}

/** Пунктир показывает, что кнопку можно взять. У взятой рамка сплошная. */
@Composable
private fun Frame(taken: Boolean, round: Boolean, modifier: Modifier) {
    val colors = MeshmapTheme.colors
    val color = if (taken) colors.text else colors.textSecondary
    Box(
        modifier.drawBehind {
            val width = (if (taken) 3.dp else 1.5.dp).toPx()
            val dashes = if (taken) null else PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
            val corner = if (round) size.minDimension / 2 else 8.dp.toPx()
            drawRoundRect(
                color, Offset(width / 2, width / 2), Extent(size.width - width, size.height - width), CornerRadius(corner - width / 2),
                Stroke(width, pathEffect = dashes),
            )
        },
    )
}

/** Чёрточка в просвете между кнопками, которые сцепились. */
@Composable
private fun Magnet(gap: Rect) {
    val size = if (gap.height <= gap.width) Extent(minOf(gap.width, MAGNET), 2f) else Extent(2f, minOf(gap.height, MAGNET))
    Box(Modifier.place(Rect(gap.center - Offset(size.width, size.height) / 2f, size)).background(MeshmapTheme.colors.text, RoundedCornerShape(1.dp)))
}

/** Подсказка и две кнопки. Если панель мешает, её отводят в сторону. */
@Composable
private fun BoxScope.Panel(work: Rearranging, screen: Density, scale: Int, onReset: () -> Unit, onDone: () -> Unit) {
    val colors = MeshmapTheme.colors
    var place by remember { mutableStateOf<Rect?>(null) }
    val corner = place?.topLeft ?: Offset.Zero
    Box(
        Modifier.offset(corner.x.dp, corner.y.dp).alpha(if (place == null) 0f else 1f)
            .onSizeChanged {
                val size = it.onScreen(screen)
                val middle = Rect(work.area.center - Offset(size.width, size.height) / 2f, size)
                if (place?.size != size) place = nearestFree(middle, work.places.values, work.area)
            }
            .pointerInput(work) {
                detectDragGestures { change, by ->
                    change.consume()
                    place = place?.translate(by / density)?.inside(work.area)
                }
            },
    ) {
        AtInterfaceSize(scale) {
            Column(
                Modifier.widthIn(max = PANEL).floating().padding(start = Space.m, end = Space.m, bottom = Space.m),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.height(24.dp), Alignment.Center) { Box(Modifier.size(32.dp, 4.dp).background(colors.textSecondary, RoundedCornerShape(2.dp))) }
                Label(
                    "Перетащите кнопку в любое место", style = MeshmapTheme.type.caption, color = colors.textSecondary,
                    maxLines = 2, align = TextAlign.Center,
                )
                Row(Modifier.padding(top = Space.m), Arrangement.spacedBy(Space.s)) {
                    WideButton("Сбросить", onReset, Modifier.weight(1f).height(Size.touch), enabled = work.moved.isNotEmpty())
                    WideButton("Готово", onDone, Modifier.weight(1f).height(Size.touch), primary = true)
                }
            }
        }
    }
}

private val PANEL = 264.dp
private const val MAGNET = 40f
