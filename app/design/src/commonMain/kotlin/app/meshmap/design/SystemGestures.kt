package app.meshmap.design

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

/**
 * Движение пальца от края экрана достаётся телефону: оно вызывает шторку, кнопки навигации или «назад».
 * Всё, что внутри, его не видит. Нажатия у края работают как обычно.
 */
@Composable
public fun Modifier.yieldToSystemGestures(): Modifier {
    val calm = rememberCalmArea()
    val placed = remember { Placed() }
    return onGloballyPositioned { placed.at = it }.pointerInput(calm) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
            if (placed.at?.localToWindow(down.position)?.let(calm::contains) != false) return@awaitEachGesture
            // Карта сдвигается, когда палец прошёл touchSlop, поэтому забираем движение раньше.
            val limit = viewConfiguration.touchSlop / 2
            var taken = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                taken = taken || event.changes.any { it.id == down.id && (it.position - down.position).getDistance() > limit }
                if (taken) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/** Сдвиг экрана ничего не перерисовывает, поэтому это не состояние. */
private class Placed {
    var at: LayoutCoordinates? = null
}

/** Окно без полос у краёв, от которых начинаются жесты телефона. */
@Composable
private fun rememberCalmArea(): Rect {
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val system = WindowInsets.systemGestures.union(WindowInsets.displayCutout)
    // Старый Android о своих жестах не рассказывает. По бокам строки телефона бывают, только когда он лежит.
    val least = with(density) { EDGE.roundToPx() }
    val leastSide = if (isLandscape()) least else 0
    return Rect(
        left = maxOf(system.getLeft(density, direction), leastSide).toFloat(),
        top = maxOf(system.getTop(density), least).toFloat(),
        right = (window.width - maxOf(system.getRight(density, direction), leastSide)).toFloat(),
        bottom = (window.height - maxOf(system.getBottom(density), least)).toFloat(),
    )
}

/** Высота строки состояния: с такой полосы Android начинает следить за жестом. */
private val EDGE = 24.dp
