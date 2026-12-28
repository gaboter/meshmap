package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.meshmap.engine.Paint

private const val FULL_TURN = 360f
private val RING = 40.dp
private val RING_SHADOW = Shadow(radius = 4.dp, color = Color(0x80000000), offset = DpOffset(0.dp, 1.dp))

/** Цвет так, как его выбирают. Тон от 0 до 360 помнится и у серого, где его не видно. Остальное от 0 до 1. */
public data class Hsv(val hue: Float, val saturation: Float, val value: Float) {
    public val color: Color get() = Color.hsv(hue, saturation, value)
    public val paint: Paint get() = Paint.Own(color.toArgb() and 0xFFFFFF)

    public companion object {
        public val Saver: Saver<Hsv, Any> = listSaver({ listOf(it.hue, it.saturation, it.value) }, { (hue, saturation, value) -> Hsv(hue, saturation, value) })

        public fun of(color: Color): Hsv = with(color) {
            val value = maxOf(red, green, blue)
            val spread = value - minOf(red, green, blue)
            val sixth = when {
                spread == 0f -> 0f
                value == red -> (green - blue) / spread
                value == green -> (blue - red) / spread + 2
                else -> (red - green) / spread + 4
            }
            Hsv((sixth * 60).mod(FULL_TURN), if (value == 0f) 0f else spread / value, value)
        }
    }
}

/** Насыщенность слева направо, яркость снизу вверх. */
@Composable
public fun ColorField(color: Hsv, onChange: (Hsv) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Radius.control)
    BoxWithConstraints(
        modifier.follow { onChange(color.copy(saturation = it.x, value = 1 - it.y)) }.semantics { contentDescription = "Поле цвета" },
    ) {
        Box(
            Modifier.fillMaxSize().clip(shape).background(Color.hsv(color.hue, 1f, 1f))
                .background(Brush.horizontalGradient(listOf(Color.White, Color.White.copy(alpha = 0f))))
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0f), Color.Black)))
                .border(1.dp, MeshmapTheme.colors.hairline, shape),
        )
        Ring(color.color, color.saturation, 1 - color.value)
    }
}

/** Все тона от красного по кругу до красного. */
@Composable
public fun HueBar(color: Hsv, onChange: (Hsv) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.fillMaxWidth().height(Size.touch).follow { onChange(color.copy(hue = it.x * FULL_TURN)) }.semantics {
            contentDescription = "Полоса тона"
            progressBarRangeInfo = ProgressBarRangeInfo(color.hue, 0f..FULL_TURN)
            setProgress { onChange(color.copy(hue = it.coerceIn(0f, FULL_TURN))); true }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(RING).background(Hues, RoundedCornerShape(Radius.control)))
        Ring(Color.hsv(color.hue, 1f, 1f), color.hue / FULL_TURN, 0.5f)
    }
}

private val Hues = Brush.horizontalGradient(List(7) { Color.hsv(it * 60f, 1f, 1f) })

/** Кружок с выбранным цветом. [x] и [y]: доли ширины и высоты. */
@Composable
private fun BoxWithConstraintsScope.Ring(color: Color, x: Float, y: Float) {
    Box(
        Modifier.align(Alignment.TopStart).offset(maxWidth * x - RING / 2, maxHeight * y - RING / 2).requiredSize(RING)
            .dropShadow(CircleShape, RING_SHADOW).background(color, CircleShape).border(4.dp, Color.White, CircleShape),
    )
}

/** Где палец: доли ширины и высоты. За краем остаётся на краю. */
@Composable
private fun Modifier.follow(onMove: (Offset) -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    return pointerInput(Unit) {
        fun send(at: Offset) = move(Offset((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f)))
        awaitEachGesture {
            val down = awaitFirstDown()
            send(down.position)
            drag(down.id) {
                it.consume()
                send(it.position)
            }
        }
    }
}
