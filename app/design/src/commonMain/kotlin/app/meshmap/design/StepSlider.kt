package app.meshmap.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ползунок с несколькими ступенями. Значение написано на самой ручке, остальные подписаны под шкалой. */
@Composable
public fun StepSlider(
    steps: List<Int>,
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: (Int) -> String = Int::toString,
) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(Radius.control)
    val index = steps.indexOf(value).coerceAtLeast(0)
    var dragged by remember { mutableStateOf<Float?>(null) }
    // Жесты живут дольше одного показа, поэтому сами по себе помнили бы самый первый onChange.
    val change by rememberUpdatedState(onChange)

    BoxWithConstraints(
        modifier.fillMaxWidth().height(76.dp).raised().padding(horizontal = Space.s).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), steps.first().toFloat()..steps.last().toFloat(), steps.size - 2)
            setProgress { target -> onChange(steps.minBy { abs(it - target) }); true }
        },
    ) {
        val step = constraints.maxWidth / steps.size.toFloat()
        val thumb = with(LocalDensity.current) { THUMB.toPx() }

        val shown = dragged ?: index.toFloat()
        val position by animateFloatAsState(shown)
        val nearest = shown.roundToInt()

        Box(
            Modifier.fillMaxSize()
                .pointerInput(steps, step) { detectTapGestures { change(steps[stepAt(it.x, step, steps.size).roundToInt()]) } }
                .pointerInput(steps, step) {
                    detectHorizontalDragGestures(
                        // Размер меняется, только когда палец отпустили: иначе ползунок уедет из-под него.
                        onDragEnd = {
                            dragged?.let { change(steps[it.roundToInt()]) }
                            dragged = null
                        },
                        onDragCancel = { dragged = null },
                    ) { finger, _ -> dragged = stepAt(finger.position.x, step, steps.size) }
                },
        ) {
            val half = with(LocalDensity.current) { (step / 2).toDp() }
            Box(Modifier.padding(start = half, end = half, top = 26.dp).fillMaxWidth().height(4.dp).background(colors.pressed))
            Row {
                steps.forEachIndexed { at, step ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (at == nearest) return@Column
                        Box(
                            Modifier.padding(top = 22.dp).size(width = 4.dp, height = 12.dp)
                                .background(colors.textSecondary, RoundedCornerShape(2.dp)),
                        )
                        Label(label(step), Modifier.padding(top = 9.dp), MeshmapTheme.type.caption, colors.textSecondary)
                    }
                }
            }
            Box(
                Modifier.align(Alignment.CenterStart).offset { IntOffset(((position + 0.5f) * step - thumb / 2).roundToInt(), 0) }.size(THUMB)
                    .clip(shape).background(colors.active),
                contentAlignment = Alignment.Center,
            ) { Label(label(steps[nearest]), style = MeshmapTheme.type.button, color = colors.textOnActive) }
        }
    }
}

/** На какой ступени палец. Дробное: ручка едет за ним плавно. */
internal fun stepAt(x: Float, step: Float, count: Int): Float = (x / step - 0.5f).coerceIn(0f, count - 1f)

private val THUMB = 48.dp
