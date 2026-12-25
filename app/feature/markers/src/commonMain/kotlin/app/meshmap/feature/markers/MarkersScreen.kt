package app.meshmap.feature.markers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.meshmap.design.Caption
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Radius
import app.meshmap.design.Screen
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.Tile
import app.meshmap.design.control
import app.meshmap.design.isLandscape
import app.meshmap.design.mapShadow
import app.meshmap.design.raised
import app.meshmap.design.scrollbar
import app.meshmap.markers.Choice
import app.meshmap.markers.ChoiceIcon
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.WHEEL_DIAMETER
import app.meshmap.markers.Wheel
import app.meshmap.markers.rememberWheelGeometry
import app.meshmap.markers.title

/** Колонка рядом с колесом. Если она уже [SIDE_COLUMN], кнопки становятся плитками, а метки идут по одной. */
private val SIDE_COLUMN = 160.dp
private val SIDE_COLUMN_MIN = 112.dp

/** Набор меток: что стоит в колесе и что лежит в запасе. Метки удерживают и тащат, нажатие ничего не переносит. */
@Composable
public fun MarkersScreen(
    kit: MarkerKit,
    pictures: Map<String, ImageBitmap>,
    onChange: (MarkerKit) -> Unit,
    onAdd: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit,
) {
    val drag = remember { MarkerDrag() }
    val onDrop = {
        val changed = drag.drop(kit)
        if (changed != kit) onChange(changed)
    }
    val fromWheel = drag.choice in kit.wheel && kit.canShrink
    val wheel = @Composable { modifier: Modifier -> WheelCard(kit, pictures, drag, onDrop, modifier) }
    val actions = @Composable { modifier: Modifier, asRow: Boolean ->
        Action(Glyph.Plus, "Добавить", onAdd, modifier, asRow)
        Action(Glyph.Trash, "Удалить", onDelete, modifier, asRow, enabled = kit.own.isNotEmpty(), danger = true)
        Action(Glyph.Share, "Поделиться", onShare, modifier, asRow, enabled = kit.own.isNotEmpty())
    }
    val spare = @Composable { columns: Int -> Spare(kit.spare, pictures, drag, onDrop, columns) }

    Screen("Колесо меток", onBack) {
        BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { drag.area = it }) {
            if (isLandscape()) {
                val side = (maxWidth - maxHeight - Space.m).coerceAtLeast(SIDE_COLUMN_MIN)
                val wide = side >= SIDE_COLUMN
                Row(Modifier.fillMaxSize(), Arrangement.spacedBy(Space.m)) {
                    wheel(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(side).fillMaxHeight()) {
                        if (fromWheel) RemoveZone(drag, Modifier.fillMaxSize()) else Scrolled {
                            actions(Modifier.fillMaxWidth(), wide)
                            Caption(HINT)
                            spare(if (wide) 2 else 1)
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    wheel(Modifier.fillMaxWidth().aspectRatio(1f))
                    if (fromWheel) RemoveZone(drag, Modifier.fillMaxWidth().heightIn(max = 240.dp).fillMaxHeight()) else {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) { actions(Modifier.weight(1f), false) }
                        Row {
                            if (kit.spare.isNotEmpty()) Caption("Метки")
                            Spacer(Modifier.weight(1f))
                            Caption(HINT)
                        }
                        Scrolled { spare(3) }
                    }
                }
            }
            drag.choice?.let { LiftedMarker(it, pictures) { drag.finger } }
        }
    }
}

private const val HINT = "Удержите и перетащите"

@Composable
private fun Scrolled(content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.scrollbar(scroll).verticalScroll(scroll), Arrangement.spacedBy(Space.s), content = content)
}

/** Плитка, а в колонке рядом с колесом строка. */
@Composable
private fun Action(
    glyph: Glyph,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    asRow: Boolean,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    if (!asRow) return Tile(glyph, text, onClick, modifier, enabled, danger)
    val content = if (danger) MeshmapTheme.colors.enemy else MeshmapTheme.colors.text
    Row(
        modifier.heightIn(min = Size.touch).control(onClick, enabled = enabled).padding(horizontal = Space.l),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(glyph, 28.dp, content)
        Label(text, style = MeshmapTheme.type.button, color = content)
    }
}

/** Колесо. Пока тащат метку из списка, в нём открыто пустое место, если оно есть. */
@Composable
private fun WheelCard(kit: MarkerKit, pictures: Map<String, ImageBitmap>, drag: MarkerDrag, onDrop: () -> Unit, modifier: Modifier) {
    val colors = MeshmapTheme.colors
    BoxWithConstraints(modifier.raised().padding(Space.l), Alignment.Center) {
        val lifted = drag.choice
        val shown = if (lifted != null && lifted !in kit.wheel && kit.hasRoom) kit.wheel + lifted else kit.wheel
        val diameter = minOf(maxWidth, maxHeight, WHEEL_DIAMETER)
        val geometry = rememberWheelGeometry(shown.size, diameter)
        SideEffect { drag.geometry = geometry }
        Wheel(
            choices = shown,
            pictures = pictures,
            geometry = geometry,
            diameter = diameter,
            color = colors.window,
            outlined = drag.slot,
            lifted = shown.indexOf(lifted).takeIf { it >= 0 },
            modifier = Modifier.onGloballyPositioned(drag::wheelAt)
                .liftable(drag, onDrop) { at -> geometry.indexAt(at)?.let(kit.wheel::getOrNull) },
        )
    }
}

/** Сюда уводят метку, чтобы убрать её с колеса. */
@Composable
private fun RemoveZone(drag: MarkerDrag, modifier: Modifier) {
    val colors = MeshmapTheme.colors
    val over = drag.overZone
    val line = if (over) colors.active else colors.strong
    Box(
        modifier.onGloballyPositioned(drag::zoneAt).clip(RoundedCornerShape(Radius.control))
            .background(if (over) colors.raised else colors.window)
            .drawWithContent {
                drawContent()
                val dashes = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))
                inset(1.dp.toPx()) {
                    drawRoundRect(line, cornerRadius = CornerRadius(Radius.control.toPx()), style = Stroke(2.dp.toPx(), pathEffect = dashes))
                }
            },
        contentAlignment = Alignment.Center,
    ) { Label("Убрать с колеса", style = MeshmapTheme.type.strong, color = if (over) colors.text else colors.textSecondary) }
}

/** Метка под пальцем, чуть выше него, чтобы её было видно. */
@Composable
private fun LiftedMarker(choice: Choice, pictures: Map<String, ImageBitmap>, at: () -> Offset) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(Radius.control)
    Column(
        Modifier.offset { (at() - Offset(50.dp.toPx(), 76.dp.toPx())).round() }.size(100.dp, 88.dp)
            .mapShadow(shape).clip(shape).background(colors.pressed).border(2.dp, colors.active, shape).padding(horizontal = Space.xs),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ChoiceIcon(choice, pictures, 44.dp)
        Label(choice.title, style = MeshmapTheme.type.caption)
    }
}

@Composable
private fun Spare(all: List<Choice>, pictures: Map<String, ImageBitmap>, drag: MarkerDrag, onDrop: () -> Unit, columns: Int) {
    MarkerGrid(all, columns) { choice, modifier ->
        MarkerTile(
            choice.title,
            modifier.height(104.dp).alpha(if (choice == drag.choice) 0.3f else 1f).liftable(drag, onDrop) { choice },
        ) { ChoiceIcon(choice, pictures, 44.dp) }
    }
}
