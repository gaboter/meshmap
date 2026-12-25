package app.meshmap.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Какая строка списка сдвинута. Одна на весь список: открыли другую, прежняя закрылась. */
@Stable
public class SwipedRow(key: Any? = null) {
    public var key: Any? by mutableStateOf(key)
        private set

    public fun open(key: Any) {
        this.key = key
    }

    public fun close() {
        key = null
    }
}

/** Строку сдвигают влево, и под ней открывается красная кнопка. Сама строка [content] ничего об этом не знает. */
@Composable
public fun SwipeRow(
    key: Any,
    swiped: SwipedRow,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val open = swiped.key == key
    val width = with(LocalDensity.current) { (BUTTON + Space.s).toPx() }
    val scope = rememberCoroutineScope()
    val shift = remember(key) { Slide(scope, if (open) -width else 0f) }
    val moved by remember(shift) { derivedStateOf { shift.at != 0f } }
    LaunchedEffect(open, shift) { shift.glide(if (open) -width else 0f) }
    val delete = {
        swiped.close()
        onDelete()
    }

    Box(
        modifier.semantics { customActions = listOf(CustomAccessibilityAction("Удалить") { delete(); true }) }.draggable(
            rememberDraggableState { shift.drag((shift.at + it).coerceIn(-width, 0f)) },
            Orientation.Horizontal,
            onDragStopped = { velocity ->
                val opening = if (velocity in -FLING..FLING) shift.at < -width / 2 else velocity < 0
                if (opening) swiped.open(key) else if (swiped.key == key) swiped.close()
                // Если строка осталась в прежнем состоянии, эффект выше не сработает.
                shift.glide(if (opening) -width else 0f)
            },
        ),
    ) {
        if (moved) Box(Modifier.matchParentSize(), Alignment.CenterEnd) { DeleteButton(delete) }
        Box(Modifier.offset { IntOffset(shift.at.roundToInt(), 0) }) {
            content()
            // Нажатие на сдвинутую строку только возвращает её на место.
            if (open) Box(Modifier.matchParentSize().clickable(null, null, onClick = swiped::close))
        }
    }
}

/** Для списка со [SwipeRow]: в горизонтальном виде сдвинутая строка не заезжает на колонку слева. */
@Composable
public fun Modifier.clipSwiped(): Modifier = if (isLandscape()) clipToBounds() else this

@Composable
private fun DeleteButton(onClick: () -> Unit) {
    val colors = MeshmapTheme.colors
    Column(
        Modifier.width(BUTTON).fillMaxHeight().control(onClick, colors.dead),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Glyph.Trash, color = colors.onDead)
        Label("Удалить", style = MeshmapTheme.type.button, color = colors.onDead)
    }
}

private val BUTTON = 96.dp

/** Точек в секунду. Быстрее этого решает направление, а не место. */
private const val FLING = 800f
