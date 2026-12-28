package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.meshmap.design.Dialog
import app.meshmap.design.Empty
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Icon
import app.meshmap.design.ListRow
import app.meshmap.design.Screen
import app.meshmap.design.SearchField
import app.meshmap.design.Space
import app.meshmap.design.SplitScreen
import app.meshmap.design.formatAge
import app.meshmap.design.isLandscape
import app.meshmap.design.rememberClock
import app.meshmap.design.scrollbar
import app.meshmap.engine.Game
import app.meshmap.engine.Player

/** Меньше этого игроков видно и без поиска. */
private const val SEARCH_FROM = 12

/** Все, кроме меня. Капитан может нажать на любого и исключить его. */
@Composable
public fun PlayersScreen(game: Game, onRemove: (Player) -> Unit, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<Player?>(null) }
    val found = remember(game.players, query) { game.playersLike(query) }
    val many = game.people.size >= SEARCH_FROM
    val title = if (many) "Игроки, ${game.people.size}" else "Игроки"
    val note = game.captainNote()
    val onPick: ((Player) -> Unit)? = if (game.isCaptain) ({ removing = it }) else null

    val search = @Composable { if (many) SearchField(query, { query = it }, "Позывной", onSearch = {}) }
    val players = @Composable { columns: Int ->
        when {
            found.isNotEmpty() -> Players(found, columns, onPick)
            query.isBlank() -> Empty("Пока только вы", glyph = Glyph.People)
            else -> Empty("Такого позывного нет", glyph = Glyph.Search)
        }
    }
    if (isLandscape()) {
        SplitScreen(side = { Header(title, onBack, note = note); search() }) { players(2) }
    } else {
        Screen(title, onBack, note) { search(); players(1) }
    }
    removing?.let { player ->
        Dialog(
            title = "Исключить «${player.name}»?",
            text = "Код отряда сменится. Остальным новый придёт сам, сканировать заново не нужно.",
            confirm = "Исключить",
            onConfirm = { onRemove(player); removing = null },
            onDismiss = { removing = null },
            danger = true,
        )
    }
}

@Composable
private fun Players(players: List<Player>, columns: Int, onPick: ((Player) -> Unit)?) {
    val now by rememberClock()
    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxWidth().scrollbar(list), list, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        items(players.chunked(columns), key = { it.first().id }) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                row.forEach { player -> PlayerRow(player, now, onPick, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PlayerRow(player: Player, now: Long, onPick: ((Player) -> Unit)?, modifier: Modifier) {
    ListRow(
        title = player.name,
        modifier = modifier,
        note = if (player.server) null else formatAge(now - player.lastHeard),
        onClick = onPick?.let { { it(player) } },
        leading = { if (player.server) Icon(Glyph.Server) },
    )
}

/** Компьютер отряда первый, люди по алфавиту. */
private fun Game.playersLike(query: String): List<Player> = players
    .filter { it.id != me && it.name.contains(query.trim(), ignoreCase = true) }
    .sortedWith(compareBy({ !it.server }, { it.name.lowercase() }))

private fun Game.captainNote(): String? {
    val captain = players.find { it.id == captain } ?: return null
    return "Капитан: ${if (captain.id == me) "вы" else captain.name}"
}

private val Player.name: String
    get() = callsign?.takeIf { it.isNotBlank() } ?: if (server) "Компьютер отряда" else "Без позывного"
