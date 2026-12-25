package app.meshmap.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.meshmap.preferences.UnitColor

private const val COLUMNS = 5

/** Мой знак всех цветов на цвете леса: таким его и будет видно в игре. */
@Composable
public fun ColorPicker(selected: UnitColor, onPick: (UnitColor) -> Unit, modifier: Modifier = Modifier) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(Radius.control)
    Column(modifier, Arrangement.spacedBy(Space.s)) {
        UnitColor.CHOICE.chunked(COLUMNS).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s)) {
                row.forEach { color ->
                    val chosen = color == selected
                    Box(
                        Modifier.weight(1f).height(Size.touch).clip(shape).background(colors.forest)
                            .border(if (chosen) 4.dp else 1.dp, if (chosen) colors.active else colors.hairline, shape)
                            .clickable(role = Role.RadioButton) { onPick(color) }
                            .semantics {
                                contentDescription = color.title
                                this.selected = chosen
                            },
                        contentAlignment = Alignment.Center,
                    ) { MeIcon(color.color, directed = true, size = Size.iconMain) }
                }
                repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Шторка «Мой цвет». Закрывать ли её после выбора, решает [onPick]. */
@Composable
public fun ColorSheet(selected: UnitColor, onPick: (UnitColor) -> Unit, onDismiss: () -> Unit) {
    SheetDialog(onDismiss) {
        SheetHeader("Мой цвет", onDismiss)
        ColorPicker(selected, onPick, Modifier.padding(top = Space.m))
    }
}

public val UnitColor.title: String
    get() = when (this) {
        UnitColor.Blue -> "Синий"
        UnitColor.Azure -> "Голубой"
        UnitColor.Sea -> "Морской"
        UnitColor.Teal -> "Бирюзовый"
        UnitColor.Emerald -> "Изумрудный"
        UnitColor.Green -> "Зелёный"
        UnitColor.Olive -> "Оливковый"
        UnitColor.Swamp -> "Болотный"
        UnitColor.Beige -> "Бежевый"
        UnitColor.Gray -> "Серый"
        UnitColor.Pink -> "Розовый"
        UnitColor.Magenta -> "Пурпурный"
        UnitColor.Plum -> "Сливовый"
        UnitColor.Lilac -> "Сиреневый"
        UnitColor.Violet -> "Фиолетовый"
    }
