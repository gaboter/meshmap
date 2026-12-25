package app.meshmap.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

/** Возврат сразу на карту из любой глубины. `null`, если возвращаться не к чему: отряд ещё не открыт. */
public val LocalToMap: ProvidableCompositionLocal<(() -> Unit)?> = staticCompositionLocalOf { null }

/**
 * «Назад». Если держать три секунды, кнопка заполнится и вернёт сразу на карту.
 *
 * Отпустили раньше: заполнение сбрасывается, и ничего не происходит. [beforeLeaving] вызывается и при обычном
 * шаге назад, и при возврате на карту.
 */
@Composable
public fun BackButton(onBack: () -> Unit, modifier: Modifier = Modifier, beforeLeaving: () -> Unit = {}) {
    val colors = MeshmapTheme.colors
    val touches = remember { MutableInteractionSource() }
    val pressed by touches.collectIsPressedAsState()
    val filled = remember { Animatable(0f) }
    val home = LocalToMap.current
    val toMap by rememberUpdatedState(home?.let { { beforeLeaving(); it() } })

    LaunchedEffect(pressed) {
        if (!pressed) {
            filled.animateTo(0f, tween(RESET_MS))
        } else if (toMap != null) {
            filled.snapTo(0f)
            // Короткое нажатие заполнять кнопку не должно.
            filled.animateTo(1f, tween(HOLD_MS - TAP_MS, delayMillis = TAP_MS, easing = LinearEasing))
            toMap?.invoke()
        }
    }

    Box(
        modifier.size(Size.touch).raised()
            // Палец отпускают уже после начала заполнения: это не шаг назад, а отменённое удержание.
            .clickable(touches, LocalIndication.current, role = Role.Button) {
                if (filled.value == 0f) {
                    beforeLeaving()
                    onBack()
                }
            }
            .semantics {
                contentDescription = "Назад"
                toMap?.let { action -> onLongClick("Сразу на карту") { action(); true } }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Glyph.Back, Size.iconLarge, colors.text)
        // Та же кнопка в обратных цветах открывается слева направо, поэтому стрелка видна всё время.
        Box(
            Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * filled.value) { this@drawWithContent.drawContent() } }
                .background(colors.active),
            contentAlignment = Alignment.Center,
        ) { Icon(Glyph.Back, Size.iconLarge, colors.textOnActive) }
    }
}

private const val HOLD_MS = 3_000
private const val TAP_MS = 300
private const val RESET_MS = 150
