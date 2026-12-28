package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.meshmap.engine.Paint

private const val COLUMNS = 5

/** Готовые цвета и «Свой цвет». [sample] рисует то, что красят: каплю или знак состояния. */
@Composable
public fun ColorPicker(
    selected: Paint,
    onPick: (Paint) -> Unit,
    /** Открыть выбор своего цвета. */
    onOwn: () -> Unit,
    modifier: Modifier = Modifier,
    sample: @Composable (Paint) -> Unit = { MeIcon(it, directed = true) },
) {
    val colors = MeshmapTheme.colors
    Column(modifier, Arrangement.spacedBy(Space.xs)) {
        UnitColor.entries.chunked(COLUMNS).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.xs)) {
                row.forEach { color ->
                    // Под образцом лежит лес: таким цвет и будет видно в игре.
                    Swatch(color.title, colors.forest, color.paint == selected, { onPick(color.paint) }, Modifier.weight(1f)) { sample(color.paint) }
                }
            }
        }
        Swatch("Свой цвет", colors.raised, selected is Paint.Own, onOwn, Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                if (selected is Paint.Own) sample(selected) else Rainbow()
                Label("Свой цвет", style = MeshmapTheme.type.strong)
            }
        }
    }
}

@Composable
private fun Swatch(name: String, back: Color, chosen: Boolean, onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(Radius.control)
    Box(
        modifier.height(Size.touch).clip(shape).background(back)
            .border(if (chosen) 4.dp else 1.dp, if (chosen) colors.active else colors.hairline, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = name
                selected = chosen
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Все цвета по кругу: значит, можно выбрать любой. */
@Composable
private fun Rainbow() {
    val hues = remember { Brush.sweepGradient(List(7) { Color.hsv(it * 60f % 360f, 0.72f, 1f) }) }
    Box(Modifier.size(Size.iconLarge).border(8.dp, hues, CircleShape))
}

/** Шторка «Мой цвет». Закрывать ли её после выбора, решает [onPick]. */
@Composable
public fun ColorSheet(selected: Paint, onPick: (Paint) -> Unit, onOwn: () -> Unit, onDismiss: () -> Unit) {
    SheetDialog(onDismiss) {
        SheetHeader("Мой цвет", onDismiss)
        ColorPicker(selected, onPick, onOwn, Modifier.padding(top = Space.m))
    }
}
