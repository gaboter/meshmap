package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Само окно: шторка снизу или, в горизонтальном виде, карточка справа у края [corner].
 * Если есть [onDrag], у шторки есть палочка и её можно утянуть вниз.
 */
@Composable
internal fun BoxScope.Sheet(
    corner: Alignment,
    onDrag: (() -> Unit)?,
    header: @Composable ColumnScope.() -> Unit = {},
    rest: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    if (isLandscape()) {
        Column(
            Modifier.align(corner).safeDrawingPadding().padding(Space.m).width(Size.sheet).panel().blockTouches()
                .padding(start = Space.l, top = Space.m, end = Space.l, bottom = Space.l),
        ) {
            header()
            Column(Modifier.scrollbar(scroll).verticalScroll(scroll), content = content)
        }
        return
    }
    val drag = onDrag?.let { rememberSheetDrag(it) }
    Column(
        Modifier.align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .then(if (drag != null) Modifier.dragged(drag, rest) else Modifier)
            .fillMaxWidth().panel(RoundedCornerShape(topStart = Radius.panel, topEnd = Radius.panel)).blockTouches()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .then(if (drag != null) Modifier.nestedScroll(drag) else Modifier)
            .padding(start = Space.l, end = Space.l, bottom = SHEET_BOTTOM),
    ) {
        if (drag != null) Handle(drag) else Box(Modifier.height(SHEET_BOTTOM))
        header()
        Column(Modifier.scrollbar(scroll).verticalScroll(scroll), content = content)
    }
}

/** Палочка сверху: за неё тянут. */
@Composable
private fun Handle(drag: SheetDrag) {
    Box(
        Modifier.fillMaxWidth().height(48.dp)
            .draggable(rememberDraggableState { drag.move(it) }, Orientation.Vertical, onDragStopped = { drag.release(it) }),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 32.dp, height = 4.dp).background(MeshmapTheme.colors.textSecondary, RoundedCornerShape(2.dp)))
    }
}

@Composable
private fun rememberSheetDrag(onDismiss: () -> Unit): SheetDrag {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismiss by rememberUpdatedState(onDismiss)
    return remember(scope, density) { SheetDrag(Slide(scope), with(density) { 600.dp.toPx() }) { dismiss() } }
}

/**
 * Где шторка относительно своего обычного места. Ниже нуля поднята выше него на столько точек,
 * выше нуля утянута вниз. Список внутри прокручивается, только когда сама шторка дальше не едет.
 */
private class SheetDrag(
    private val slide: Slide,
    /** Быстрее этого бросок решает, куда поедет шторка. */
    private val fling: Float,
    private val onDismiss: () -> Unit,
) : NestedScrollConnection {
    val position get() = slide.at
    var height = 0
    var room = 0

    /** Возвращает, сколько движения шторка взяла себе. */
    fun move(delta: Float): Float {
        val from = slide.at
        slide.drag((from + delta).coerceIn(-room.toFloat(), height.toFloat()))
        return slide.at - from
    }

    fun release(velocity: Float) {
        val flung = velocity > fling || velocity < -fling
        val raised = -room.toFloat()
        when {
            position > 0 && (if (flung) velocity > 0 else position > height / 3) -> slide.glide(height.toFloat(), onDismiss)
            position < 0 && (if (flung) velocity < 0 else position < raised / 2) -> slide.glide(raised)
            else -> slide.glide(0f)
        }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y < 0) Offset(0f, move(available.y)) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y > 0) Offset(0f, move(available.y)) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (position == 0f || position == -room.toFloat()) return Velocity.Zero
        release(available.y)
        return available
    }
}

private fun Modifier.dragged(drag: SheetDrag, rest: Float) = layout { measurable, constraints ->
    val full = constraints.maxHeight
    val limit = (full * rest).roundToInt()
    val position = drag.position.roundToInt()
    val allowed = (limit - position.coerceAtMost(0)).coerceAtMost(full)
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = allowed))
    drag.height = placeable.height
    drag.room = if (placeable.height < allowed) (placeable.height - limit).coerceAtLeast(0) else full - limit
    layout(placeable.width, placeable.height) { placeable.place(0, position.coerceAtLeast(0)) }
}

/** Чтобы нажатие внутри окна не считалось нажатием мимо. */
private fun Modifier.blockTouches() = clickable(null, null) {}

private val SHEET_BOTTOM = 20.dp

/** Верх шторки: что это и крестик. */
@Composable
public fun SheetHeader(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    note: String? = null,
    leading: @Composable () -> Unit = {},
) {
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(Space.m), Alignment.CenterVertically) {
        leading()
        Column(Modifier.weight(1f)) {
            Label(title, style = MeshmapTheme.type.title, maxLines = 2)
            if (note != null) Label(note, style = MeshmapTheme.type.caption, color = MeshmapTheme.colors.textSecondary)
        }
        IconButton(Glyph.Close, "Закрыть", onDismiss)
    }
}
