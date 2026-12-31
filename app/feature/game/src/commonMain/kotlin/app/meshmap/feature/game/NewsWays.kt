package app.meshmap.feature.game

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Sign
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.rememberClock
import app.meshmap.engine.Game
import app.meshmap.engine.Player
import app.meshmap.engine.SquadPace
import app.meshmap.server.ServerStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Откуда сейчас идут новости о бойце. [bluetooth]: какой знак показать, `null`: по Bluetooth не идут. */
internal data class NewsWays(val bluetooth: Sign?, val server: Boolean)

/** [onServer]: чьи телефоны подключены к серверу, `null`: у меня самого связи с ним нет. */
internal fun Player.newsWays(onServer: Set<Long>?, now: Long, pace: SquadPace): NewsWays {
    // Стоящий на месте напоминает о себе раз в freshMs, поэтому одну новость можно и пропустить.
    fun isRecent(at: Long?) = at != null && now - at < pace.freshMs * 2
    return NewsWays(
        bluetooth = link?.let(Sign::of) ?: Sign.LinkRelay.takeIf { isRecent(byBluetooth) },
        // Новость, которую раньше принёс Bluetooth, сервер второй раз не пришлёт. Поэтому важно и то, на связи ли с ним боец.
        server = onServer != null && (id in onServer || isRecent(byServer)),
    )
}

/** Состояние связи меняется с каждым пакетом, а это редко. */
@Composable
internal fun StateFlow<ServerStatus?>.phonesOnServer(): Set<Long>? {
    val phones = remember(this) { map { it.phonesOnline }.distinctUntilChanged() }
    return phones.collectAsStateWithLifecycle(value.phonesOnline).value
}

private val ServerStatus?.phonesOnline: Set<Long>? get() = this?.takeIf { it.phase == ServerStatus.Phase.Online }?.phones

/** Место под каждый знак постоянное, чтобы список не прыгал. */
@Composable
internal fun NewsWaysIcons(player: Player, game: Game, onServer: Set<Long>?) {
    val now by rememberClock()
    val ways = player.newsWays(onServer, now, game.pace)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        Box(Modifier.size(Size.icon)) {
            ways.bluetooth?.let { Icon(it, Size.icon, Modifier.semantics { contentDescription = "По Bluetooth" }) }
        }
        if (game.server != null) {
            Box(Modifier.size(Size.icon)) {
                if (ways.server) Icon(Glyph.Server, modifier = Modifier.semantics { contentDescription = "Через сервер" })
            }
        }
    }
}
