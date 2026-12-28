package app.meshmap.feature.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.meshmap.design.Dialog
import app.meshmap.design.Glyph
import app.meshmap.design.Header
import app.meshmap.design.Input
import app.meshmap.design.Label
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Screen
import app.meshmap.design.ScrollColumn
import app.meshmap.design.ServerRow
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.Spinner
import app.meshmap.design.SplitScreen
import app.meshmap.design.SwitchRow
import app.meshmap.design.WideButton
import app.meshmap.design.formatAge
import app.meshmap.design.formatSize
import app.meshmap.design.isConnecting
import app.meshmap.design.isLandscape
import app.meshmap.design.raised
import app.meshmap.design.rememberClock
import app.meshmap.design.silentSince
import app.meshmap.engine.Game
import app.meshmap.engine.Server
import app.meshmap.server.ServerQuality
import app.meshmap.server.ServerStatus
import app.meshmap.server.ServerStatus.Phase

/** Сервер отряда: подключить, посмотреть связь, раздать остальным. */
@Composable
public fun ServerScreen(
    game: Game,
    status: ServerStatus?,
    /** Имя компьютера, к которому подключаемся прямо сейчас. */
    connecting: String?,
    onScan: () -> Unit,
    onConnect: (link: String) -> Unit,
    onShare: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
) {
    val server = game.server
    val content = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            when {
                connecting != null -> ListRow("Подключаем к «$connecting»", note = "Обычно это несколько секунд", trailing = { Spinner() })
                server != null -> if (status != null) Connected(game, server, status, onScan, onShare, onRetry, onDisconnect)
                else -> NotConnected(onScan, onConnect)
            }
        }
    }
    if (isLandscape()) {
        SplitScreen(side = { Header("Сервер", onBack) }) { Column { ScrollColumn { content() } } }
    } else {
        Screen("Сервер", onBack) { ScrollColumn { content() } }
    }
}

private val Tall = Modifier.heightIn(min = Size.mainButton)

@Composable
private fun NotConnected(onScan: () -> Unit, onConnect: (String) -> Unit) {
    var link by rememberSaveable { mutableStateOf("") }
    val ready = link.isNotBlank()
    val connect = { if (ready) onConnect(link) }
    WideButton("Сканировать код", onScan, Tall, Glyph.Code, primary = !ready)
    Input(link, { link = it }, hint = "Вставьте ссылку", onDone = connect, link = true)
    WideButton("Подключиться", connect, Tall, Glyph.Link, primary = ready, enabled = ready)
    Note(
        "Код и ссылка есть в meshmap на компьютере. Если он далеко, включите на нём доступ через интернет. " +
            "Компьютер увидит карту, игроков и метки. Подключиться достаточно одному, остальные получат адрес по Bluetooth.",
    )
}

@Composable
private fun Connected(
    game: Game,
    server: Server,
    status: ServerStatus,
    onScan: () -> Unit,
    onShare: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val now by rememberClock()
    var asking by rememberSaveable { mutableStateOf(false) }
    val lost = status.quality(now) == ServerQuality.None && !status.isConnecting(now)

    ServerRow(server.card.name, status, now)
    when {
        lost -> {
            Indicators(
                "Связь была" to if (status.phase == Phase.Connecting) "пока ни разу" else formatAge(now - status.silentSince),
                "Не отправлено" to server.waiting.toString(),
            )
            Note("Bluetooth работает как обычно. Телефон сам пробует подключиться каждые полминуты и потом отправит всё, что накопилось.")
            WideButton(if (status.trying) "Подключаемся" else "Подключиться ещё раз", onRetry, Tall, Glyph.Refresh, primary = true, enabled = !status.trying)
            WideButton("Сканировать заново", onScan, Tall, Glyph.Code)
        }
        status.isConnecting(now) -> Note("Ищем компьютер в этой сети Wi-Fi и через интернет.")
        else -> {
            Indicators(
                "Связь" to if (status.local) "Wi-Fi" else "Интернет",
                "Отправлено" to formatSize(status.sentBytes),
                "Принято" to formatSize(status.receivedBytes),
                "Связь была" to formatAge(now - (status.exchangedAt ?: status.since)),
            )
            Sharing(game, server, status, onShare)
        }
    }
    ListRow("Отключиться от сервера", danger = true, onClick = { asking = true })
    if (asking) {
        Dialog(
            title = "Отключиться от сервера?",
            text = if (server.shared) "Отключится только этот телефон. У остальных связь с сервером останется." else "Подключить его снова можно кодом или ссылкой.",
            confirm = "Отключиться",
            onConfirm = { asking = false; onDisconnect() },
            onDismiss = { asking = false },
            danger = true,
        )
    }
}

/** Перестать раздавать может только тот, кто раздал, или капитан. Остальным видно, чей это сервер. */
@Composable
private fun Sharing(game: Game, server: Server, status: ServerStatus, onShare: (Boolean) -> Unit) {
    val people = game.people
    val online = people.count { it.id in status.phones }
    val connected = "${if (online == 1) "Подключён" else "Подключены"} $online из ${people.size}"
    if (!server.shared || server.sharedBy == game.me || game.isCaptain) {
        SwitchRow("Подключать всех", server.shared, onShare, note = connected.takeIf { server.shared })
    } else {
        val author = people.find { it.id == server.sharedBy }?.callsign?.ifBlank { null }
        ListRow(if (author == null) "Сервер раздан отряду" else "Сервер раздаёт $author", note = connected)
    }
}

/** Показатели связи: слева что это, справа значение. */
@Composable
private fun Indicators(vararg rows: Pair<String, String>) {
    val colors = MeshmapTheme.colors
    Column(Modifier.fillMaxWidth().raised().padding(vertical = Space.s)) {
        rows.forEach { (name, value) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = Space.l),
                horizontalArrangement = Arrangement.spacedBy(Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(name, Modifier.weight(1f), color = colors.textSecondary)
                Label(value, style = MeshmapTheme.type.strong)
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Label(text, Modifier.padding(vertical = Space.xs), color = MeshmapTheme.colors.textSecondary, maxLines = 8)
}
