package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.meshmap.design.Dialog
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.IconButton
import app.meshmap.design.Label
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Screen
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.VitalsIcon
import app.meshmap.design.clipSwiped
import app.meshmap.design.isLandscape
import app.meshmap.design.scrollbar
import app.meshmap.engine.Vitals

private const val TITLE = "Кнопки состояния"

/** Мои кнопки состояния по порядку. [current]: номер моего состояния сейчас. */
@Composable
public fun VitalsButtonsScreen(
    buttons: List<Vitals>,
    current: Int?,
    onAdd: () -> Unit,
    onEdit: (Vitals) -> Unit,
    onRemove: (Vitals) -> Unit,
    onBack: () -> Unit,
) {
    var removing by remember { mutableStateOf<Vitals?>(null) }
    val add = @Composable { IconButton(Glyph.Plus, "Новая кнопка", onAdd) }
    Screen(TITLE, onBack, action = add) {
        // Рядом с разделами общей шапки нет, поэтому плюс стоит в своей.
        if (isLandscape()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(TITLE, Modifier.weight(1f), MeshmapTheme.type.title)
                add()
            }
        }
        if (buttons.isEmpty()) Empty("Кнопок нет, вы всегда «Жив»", glyph = Glyph.Status)
        Buttons(buttons, onEdit, onRemove = { if (it.asksToRemove(current)) removing = it else onRemove(it) })
    }
    removing?.let { button ->
        Dialog(
            title = "Удалить «${button.title}»?",
            text = if (button.id == current) "Сейчас вы в этом состоянии. После удаления станете «Жив»." else null,
            confirm = "Удалить",
            onConfirm = { onRemove(button); removing = null },
            onDismiss = { removing = null },
            danger = true,
        )
    }
}

@Composable
private fun Buttons(buttons: List<Vitals>, onEdit: (Vitals) -> Unit, onRemove: (Vitals) -> Unit) {
    val list = rememberLazyListState()
    val swiped = remember { SwipedRow() }
    LazyColumn(Modifier.fillMaxWidth().clipSwiped().scrollbar(list), list, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        items(buttons, key = { it.id }) { button ->
            SwipeRow(button.id, swiped, onDelete = { onRemove(button) }) { ButtonRow(button, onClick = { onEdit(button) }) }
        }
    }
}

@Composable
internal fun ButtonRow(button: Vitals, glyph: Glyph = Glyph.Forward, onClick: () -> Unit) {
    ListRow(
        button.title, minHeight = Size.mainButton, onClick = onClick,
        leading = { VitalsIcon(button, Size.iconMain) },
        trailing = { Icon(glyph) },
    )
}

/** Свою кнопку потом не вернуть, а вместе с нынешней сменится и состояние. «Жив» остаётся «Жив» и без кнопки. */
internal fun Vitals.asksToRemove(current: Int?): Boolean = id > Vitals.DEAD || id == current && !isAlive
