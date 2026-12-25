package app.meshmap.feature.maps

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Space
import app.meshmap.design.mapShadow
import app.meshmap.design.yieldToSystemGestures
import app.meshmap.geo.Mercator
import app.meshmap.geo.ScreenPoint
import app.meshmap.geo.Viewport
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val LINE = 3.dp
private val HANDLE = 32.dp
private val HANDLE_TOUCH = 56.dp
private val TURN_HANDLE = 48.dp
private val TURN_GAP = 48.dp

/** От нижнего края картинки до середины подписи с углом. */
private val ANGLE_GAP = 23.dp

/** Больше этого разметка не умеет. Рисованию предел не нужен, только касаниям. */
private const val MAX_TOUCH_SIDE = 30_000

/** Около севера картинка сама встаёт ровно. */
private const val SNAP_DEGREES = 1.5

/** Где рамка сейчас на экране. */
private class OnScreen(private val placement: Placement, private val view: Viewport) {
    val turn = (placement.turn - view.bearing).toFloat()
    val center = view.toScreen(placement.center).toOffset()
    val size = Size((placement.width * view.worldSize).toFloat(), (placement.height * view.worldSize).toFloat())

    fun corner(corner: Corner): Offset = view.toScreen(placement.corners[corner.ordinal]).toOffset()

    /** Точка напротив середины верхнего края, на [gap] дальше от картинки. Отрицательный [gap] смотрит вниз. */
    fun above(gap: Float): Offset = center + rotate(Offset(0f, -size.height / 2 - gap), turn)
    fun below(gap: Float): Offset = center + rotate(Offset(0f, size.height / 2 + gap), turn)
}

/**
 * То, что ставят, поверх карты. Пока это двигают, оно рисуется здесь, а не самой картой: так оно не отстаёт от пальца.
 *
 * [onChange] `null`: только показать, без ручек.
 */
@Composable
internal fun PlacedFrame(framed: Framed, placement: Placement, view: Viewport, opacity: Float, onChange: ((Placement) -> Unit)?) {
    val colors = MeshmapTheme.colors
    val at = OnScreen(placement, view)
    Canvas(Modifier.fillMaxSize()) {
        withTransform({
            translate(at.center.x, at.center.y)
            rotate(at.turn, Offset.Zero)
            translate(-at.size.width / 2, -at.size.height / 2)
        }) {
            drawFramed(framed, at.size.width, at.turn, opacity, pin = colors.text, outline = colors.outline)
            drawRect(colors.active, size = at.size, style = Stroke(LINE.toPx()))
        }
        if (onChange != null) drawLine(colors.active, at.above(0f), at.above(TURN_GAP.toPx()), LINE.toPx())
    }
    if (onChange != null) {
        Body(placement, view, onChange)
        Angle(placement.turn, at)
        Handles(placement, view, onChange)
    }
}

/** Сама картинка: её двигают одним пальцем, а двумя тянут и поворачивают. */
@Composable
private fun Body(placement: Placement, view: Viewport, onChange: (Placement) -> Unit) {
    val current by rememberUpdatedState(placement)
    val currentView by rememberUpdatedState(view)
    val currentOnChange by rememberUpdatedState(onChange)
    val at = OnScreen(placement, view)
    val width = at.size.width.roundToInt().coerceIn(1, MAX_TOUCH_SIDE)
    val height = at.size.height.roundToInt().coerceIn(1, MAX_TOUCH_SIDE)
    Box(
        Modifier.offset { (at.center - Offset(width / 2f, height / 2f)).round() }
            // Картинка может быть больше экрана, поэтому обычные ограничения разметки ей не подходят.
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(width, height))
                layout(0, 0) { placeable.place(0, 0) }
            }
            .graphicsLayer { rotationZ = at.turn }
            .yieldToSystemGestures()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, turn ->
                    // Сдвиг приходит в осях самой картинки, а она повёрнута.
                    val now = OnScreen(current, currentView)
                    val (x, y) = currentView.ground(now.center + rotate(pan, now.turn))
                    currentOnChange(current.copy(x = x, y = y).scaled(zoom.toDouble()).turned(turn.toDouble()))
                }
            },
    )
}

@Composable
private fun Handles(placement: Placement, view: Viewport, onChange: (Placement) -> Unit) {
    val current by rememberUpdatedState(placement)
    val currentView by rememberUpdatedState(view)
    val gap = with(LocalDensity.current) { TURN_GAP.toPx() }
    Corner.entries.forEach { corner ->
        Handle(HANDLE, { OnScreen(current, currentView).corner(corner) }, "Угол") { to ->
            val (x, y) = currentView.ground(to)
            onChange(current.resized(corner, x, y))
        }
    }
    Handle(TURN_HANDLE, { OnScreen(current, currentView).above(gap) }, "Повернуть", { Icon(Glyph.Rotate, 28.dp, MeshmapTheme.colors.textOnActive) }) { to ->
        val (x, y) = currentView.ground(to)
        val next = current.facing(x, y)
        val offNorth = abs((next.turn + 180).mod(360.0) - 180)
        onChange(if (offNorth < SNAP_DEGREES) next.copy(turn = 0.0) else next)
    }
}

/** Круглая ручка, за которую тянут. [at]: где она сейчас. */
@Composable
private fun Handle(size: Dp, at: () -> Offset, name: String, icon: @Composable () -> Unit = {}, onDrag: (to: Offset) -> Unit) {
    val colors = MeshmapTheme.colors
    val currentOnDrag by rememberUpdatedState(onDrag)
    val touch = maxOf(HANDLE_TOUCH, size)
    Box(
        Modifier.offset { (at() - Offset(touch.toPx() / 2, touch.toPx() / 2)).round() }.size(touch)
            .semantics { contentDescription = name }
            .pointerInput(Unit) {
                var finger = Offset.Zero
                detectDragGestures(onDragStart = { finger = at() }) { change, amount ->
                    change.consume()
                    finger += amount
                    currentOnDrag(finger)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size).mapShadow(CircleShape).clip(CircleShape).background(colors.active).border(LINE, colors.window, CircleShape),
            contentAlignment = Alignment.Center,
        ) { icon() }
    }
}

/** На сколько картинка повёрнута от севера. Едет вместе с ней под её нижним краем. */
@Composable
private fun Angle(turn: Double, at: OnScreen) {
    val degrees = ((turn + 180).mod(360.0) - 180).roundToInt()
    if (degrees == 0) return
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val middle = Offset(placeable.width / 2f, placeable.height / 2f)
                layout(0, 0) { placeable.place((at.below(ANGLE_GAP.toPx()) - middle).round()) }
            }
            .clip(RoundedCornerShape(4.dp)).background(MeshmapTheme.colors.float).padding(horizontal = Space.s, vertical = 1.dp),
    ) { Label("$degrees°", style = MeshmapTheme.type.strong.copy(fontWeight = FontWeight.SemiBold)) }
}

@Composable
internal fun DashedFrame(modifier: Modifier) {
    val color = MeshmapTheme.colors.active
    Canvas(modifier) {
        val dashes = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))
        drawRoundRect(color, cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = dashes))
    }
}

/** Поворот по часовой стрелке, как на экране. */
internal fun rotate(vector: Offset, degrees: Float): Offset {
    val angle = degrees * PI.toFloat() / 180
    return Offset(vector.x * cos(angle) - vector.y * sin(angle), vector.x * sin(angle) + vector.y * cos(angle))
}

/** Точка экрана в координатах [Placement]. */
private fun Viewport.ground(at: Offset): Pair<Double, Double> =
    toPlace(ScreenPoint(at.x.toDouble(), at.y.toDouble())).let { Mercator.x(it.lon) to Mercator.y(it.lat) }

private fun ScreenPoint.toOffset() = Offset(x.toFloat(), y.toFloat())
