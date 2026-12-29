package app.meshmap.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.ColorSheet
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Icon
import app.meshmap.design.ListRow
import app.meshmap.design.MeIcon
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.Size
import app.meshmap.design.SplitScreen
import app.meshmap.design.WideButton
import app.meshmap.design.color
import app.meshmap.design.control
import app.meshmap.design.isLandscape
import app.meshmap.design.plural
import app.meshmap.design.rememberClock
import app.meshmap.engine.Game
import app.meshmap.preferences.UserSettings
import app.meshmap.server.ServerStatus
import kotlinx.coroutines.flow.StateFlow

/** В горизонтальном виде все строки слева видны без прокрутки, поэтому они ниже. */
private val ROW = 76.dp
private val LOW_ROW = 68.dp

/** Отряд: код, люди, мой цвет и частота обмена. */
@Composable
public fun SquadScreen(
    game: Game,
    callsign: String,
    settings: UserSettings,
    server: StateFlow<ServerStatus?>,
    onChange: (UserSettings) -> Unit,
    onCode: () -> Unit,
    onPlayers: () -> Unit,
    onCallsign: () -> Unit,
    onOwnColor: () -> Unit,
    onPace: () -> Unit,
    onServer: () -> Unit,
    onLeave: () -> Unit,
    onBack: () -> Unit,
) {
    val landscape = isLandscape()
    val rowHeight = if (landscape) LOW_ROW else ROW
    var painting by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }

    val people = @Composable {
        val button = if (landscape) Modifier.height(LOW_ROW) else Modifier.heightIn(min = Size.mainButton)
        WideButton("Код отряда", onCode, button, Glyph.Code, primary = true)
        val count = plural(game.people.size.toLong(), "человек", "человека", "человек")
        ListRow("Игроки", note = count, minHeight = rowHeight, onClick = onPlayers)
        ListRow("Позывной", note = callsign, minHeight = rowHeight, onClick = onCallsign)
    }
    val myself = @Composable {
        ListRow("Мой цвет", minHeight = rowHeight, onClick = { painting = true }, trailing = {
            MeIcon(settings.color, directed = true, size = DROP)
            Icon(Glyph.Forward)
        })
        ListRow("Частота обмена", note = game.pace.rule.summary, minHeight = rowHeight, onClick = onPace)
        ListRow("Выйти из отряда", danger = true, minHeight = rowHeight, onClick = { leaving = true })
    }
    val serverButton = @Composable { ServerButton(server, onServer) }

    if (landscape) {
        SplitScreen(
            side = {
                Header("Отряд", onBack, action = serverButton)
                ScrollColumn { people() }
            },
            sideWidth = Modifier.fillMaxWidth(0.55f),
            pane = { Column { ScrollColumn { myself() } } },
        )
    } else {
        Screen("Отряд", onBack, action = serverButton) { ScrollColumn { people(); myself() } }
    }
    if (painting) {
        ColorSheet(
            selected = settings.color,
            onPick = { painting = false; onChange(settings.copy(color = it)) },
            // Шторка остаётся открытой: после «Готово» в ней видно, что выбран свой цвет.
            onOwn = onOwnColor,
            onDismiss = { painting = false },
        )
    }
    if (leaving) LeaveDialog(game, onLeave, onDismiss = { leaving = false })
}

/** Цвет значка показывает связь с сервером. Статус меняется часто, поэтому читается только здесь. */
@Composable
private fun ServerButton(server: StateFlow<ServerStatus?>, onClick: () -> Unit) {
    val status by server.collectAsStateWithLifecycle()
    val now by rememberClock()
    val color = status?.color(now) ?: MeshmapTheme.colors.text
    Box(Modifier.size(Size.touch).control(onClick).semantics { contentDescription = "Сервер" }, Alignment.Center) {
        Icon(Glyph.Server, Size.iconLarge, color)
    }
}
