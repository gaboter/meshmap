package app.meshmap.feature.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.meshmap.design.Dialog
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.ListRow
import app.meshmap.design.Screen
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.clipSwiped
import app.meshmap.design.formatDay
import app.meshmap.design.isLandscape
import app.meshmap.design.scrollbar
import app.meshmap.engine.GameCard

/** Отряды, в которых я уже был. Нажатие сразу возвращает в отряд, удаление смахиванием. */
@Composable
public fun SquadsScreen(squads: List<GameCard>, onResume: (GameCard) -> Unit, onDelete: (GameCard) -> Unit, onBack: () -> Unit) {
    var deleting by remember { mutableStateOf<GameCard?>(null) }
    val list = @Composable {
        if (squads.isEmpty()) Empty("Отрядов пока нет", glyph = Glyph.History)
        Squads(squads, onResume, onDelete = { deleting = it })
    }
    if (isLandscape()) SplitScreen(side = { Header("Мои отряды", onBack) }, pane = list) else Screen("Мои отряды", onBack) { list() }

    deleting?.let { squad ->
        Dialog(
            title = "Удалить «${squad.name}»?",
            text = if (squad.canResume) "Вернуться можно будет только по коду отряда. Треки останутся." else "Треки останутся.",
            confirm = "Удалить",
            onConfirm = { onDelete(squad); deleting = null },
            onDismiss = { deleting = null },
            danger = true,
        )
    }
}

@Composable
private fun Squads(squads: List<GameCard>, onResume: (GameCard) -> Unit, onDelete: (GameCard) -> Unit) {
    val list = rememberLazyListState()
    val swiped = remember { SwipedRow() }
    LazyColumn(Modifier.fillMaxWidth().clipSwiped().scrollbar(list), list, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        items(squads, key = { it.id }) { squad ->
            val day = formatDay(squad.openedAt)
            SwipeRow(squad.id, swiped, onDelete = { onDelete(squad) }) {
                ListRow(
                    title = squad.name,
                    note = if (squad.canResume) day else "$day, больше не действует",
                    onClick = if (squad.canResume) ({ onResume(squad) }) else null,
                )
            }
        }
    }
}
