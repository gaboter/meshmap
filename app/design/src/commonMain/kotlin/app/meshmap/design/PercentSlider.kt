package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Ползунок с названием, от 0 до 100%. Значение написано на самой ручке. */
@Composable
public fun PercentSlider(title: String, percent: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(Radius.control)
    val change by rememberUpdatedState(onChange)

    Row(
        modifier.fillMaxWidth().height(76.dp).raised()
            // Касание мимо шкалы не должно доставаться карте под ползунком.
            .pointerInput(Unit) {}
            .padding(horizontal = Space.l)
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 0f..100f)
                setProgress { change(it.roundToInt().coerceIn(0, 100)); true }
            },
        horizontalArrangement = Arrangement.spacedBy(Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(title, style = MeshmapTheme.type.button)
        BoxWithConstraints(
            Modifier.weight(1f).height(THUMB).pointerInput(Unit) {
                fun pick(x: Float) = change(percentAt(x, size.width.toFloat(), THUMB.toPx()))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pick(down.position.x)
                    drag(down.id) {
                        it.consume()
                        pick(it.position.x)
                    }
                }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            val passed = (maxWidth - THUMB) * (percent / 100f)
            Box(Modifier.fillMaxWidth().height(4.dp).background(colors.pressed))
            Box(Modifier.width(passed).height(4.dp).background(colors.active))
            Box(Modifier.offset(x = passed).size(THUMB).clip(shape).background(colors.active), Alignment.Center) {
                Label("$percent%", style = MeshmapTheme.type.button, color = colors.textOnActive)
            }
        }
    }
}

/** Ручка стоит серединой под пальцем и за края шкалы не выходит. */
internal fun percentAt(x: Float, width: Float, thumb: Float): Int =
    ((x - thumb / 2) / (width - thumb) * 100).roundToInt().coerceIn(0, 100)

private val THUMB = 48.dp
