package app.meshmap.feature.settings

import androidx.compose.runtime.Composable
import app.meshmap.design.Dialog
import app.meshmap.engine.Game

/** Выйти просят и на экране отряда, и кнопкой в уведомлении. */
@Composable
public fun LeaveDialog(game: Game, onLeave: () -> Unit, onDismiss: () -> Unit) {
    val back = "Треки сохранятся, вернуться можно из «Моих отрядов»."
    val text = if (game.isCaptain && game.people.size > 1) "Капитаном станет тот, кто вошёл следующим. $back" else back
    Dialog("Выйти из отряда?", text, "Выйти", onLeave, onDismiss, danger = true)
}
