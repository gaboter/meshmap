package app.meshmap.feature.game

import app.meshmap.markers.Choice
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.meshmap.design.Choice
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.isLandscape
import app.meshmap.design.panel
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.WHEEL_DIAMETER
import app.meshmap.markers.Wheel
import app.meshmap.markers.rememberWheelGeometry
import app.meshmap.preferences.UserSettings

private val RADIUS = WHEEL_DIAMETER / 2
private val HOLE = 48.dp
private val MARGIN = 12.dp
/** Высота панели со сроком: колесо на неё не заходит. */
private val LIFETIME_HEIGHT = 170.dp

/** Колесо меток вокруг точки, на которой удержали палец. */
@Composable
internal fun MarkerWheel(
    at: Offset,
    kit: MarkerKit,
    pictures: Map<String, ImageBitmap>,
    minutes: Int,
    onMinutes: (Int) -> Unit,
    onPick: (Choice) -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val landscape = isLandscape()
    BoxWithConstraints(Modifier.fillMaxSize().clickable(null, null, onClick = onDismiss)) {
        val area = Rect(
            left = 0f,
            top = 0f,
            right = constraints.maxWidth - with(density) { if (landscape) Size.sidePanel.toPx() else 0f },
            bottom = constraints.maxHeight - with(density) { if (landscape) 0f else LIFETIME_HEIGHT.toPx() },
        )
        val center = remember(at, area) { density.wheelCenter(at, area) }
        val geometry = rememberWheelGeometry(kit.wheel.size, WHEEL_DIAMETER)
        Wheel(
            choices = kit.wheel,
            pictures = pictures,
            geometry = geometry,
            diameter = WHEEL_DIAMETER,
            modifier = Modifier.offset { (center - Offset(RADIUS.toPx(), RADIUS.toPx())).round() }
                .pointerInput(kit, onPick, onDismiss) {
                    detectTapGestures { tap -> geometry.indexAt(tap)?.let { onPick(kit.wheel[it]) } ?: onDismiss() }
                },
        )
        Lifetime(minutes, onMinutes, landscape)
    }
}

/** По центру точки, если колесо помещается. Иначе рядом, чтобы точка осталась видна. */
private fun Density.wheelCenter(at: Offset, area: Rect): Offset {
    val reach = (RADIUS + MARGIN).toPx()
    fun fit(value: Float, from: Float, to: Float) =
        if (to - from < reach * 2) (from + to) / 2 else value.coerceIn(from + reach, to - reach)

    val fitted = Offset(fit(at.x, area.left, area.right), fit(at.y, area.top, area.bottom))
    if ((fitted - at).getDistance() < HOLE.toPx() / 2) return fitted

    val beside = reach + HOLE.toPx() / 2
    val y = if (at.y - area.top > area.bottom - at.y) at.y - beside else at.y + beside
    return Offset(fitted.x, fit(y, area.top, area.bottom))
}

@Composable
private fun BoxScope.Lifetime(minutes: Int, onMinutes: (Int) -> Unit, landscape: Boolean) {
    val place = if (landscape) {
        Modifier.align(Alignment.CenterEnd).width(Size.sidePanel).fillMaxHeight()
    } else {
        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
    }
    Column(
        place.panel().clickable(null, null) {}.safeDrawingPadding().padding(Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.Bottom),
    ) {
        Label("Сколько держать", style = MeshmapTheme.type.caption, color = MeshmapTheme.colors.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            UserSettings.MARKER_MINUTES.forEach { option ->
                Choice(lifetimeTitle(option), option == minutes, { onMinutes(option) }, Modifier.weight(1f))
            }
        }
    }
}
