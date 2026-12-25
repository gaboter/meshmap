package app.meshmap.feature.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.IconButton
import app.meshmap.design.Label
import app.meshmap.design.MapSheet
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.SheetHeader
import app.meshmap.design.Sign
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.SwitchRow
import app.meshmap.design.VitalsIcon
import app.meshmap.design.control
import app.meshmap.design.distanceTo
import app.meshmap.design.formatAge
import app.meshmap.design.formatDistance
import app.meshmap.design.isLandscape
import app.meshmap.design.title
import app.meshmap.engine.Game
import app.meshmap.engine.Marker
import app.meshmap.engine.Place
import app.meshmap.engine.Player
import app.meshmap.engine.Vitals
import app.meshmap.map.MapTarget
import app.meshmap.markers.OwnIcon

@Composable
internal fun VitalsSheet(self: Player?, onPick: (Vitals) -> Unit, onDismiss: () -> Unit) {
    val current = self?.vitals ?: Vitals.Alive
    MapSheet(onDismiss, header = { SheetHeader("Моё состояние", onDismiss) }) {
        Column(Modifier.padding(top = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Vitals.entries.forEach { VitalsButton(it, selected = it == current, onClick = { onPick(it) }) }
        }
    }
}

@Composable
private fun VitalsButton(vitals: Vitals, selected: Boolean, onClick: () -> Unit) {
    val colors = MeshmapTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (isLandscape()) Size.mainButton else Size.wideButton)
            .control(onClick, if (selected) colors.active else colors.raised).padding(horizontal = Space.xl),
        horizontalArrangement = Arrangement.spacedBy(Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VitalsIcon(vitals, 48.dp, onActive = selected)
        Label(vitals.title, style = MeshmapTheme.type.title, color = if (selected) colors.textOnActive else colors.text)
    }
}

/** За выбранным бойцом наблюдают, глядя на карту, поэтому она остаётся живой: нажатие мимо окно не закрывает. */
@Composable
internal fun UnitSheet(
    player: Player,
    from: Place?,
    now: Long,
    /** Карта сейчас идёт за этим бойцом. */
    watching: Boolean,
    onWatch: () -> Unit,
    onTrail: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MeshmapTheme.colors
    MapSheet(onDismiss, onTapOutside = null) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            UnitIcon(player, 44.dp)
            Column(Modifier.weight(1f)) {
                Label(player.name, style = MeshmapTheme.type.title)
                val since = player.vitalsSince
                if (player.vitals != Vitals.Alive && since != null) {
                    Label(
                        "${player.vitals.title} ${formatAge(now - since)}",
                        style = MeshmapTheme.type.caption,
                        color = colors.textSecondary,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                val distance = player.distanceFrom(from)
                Label(
                    when {
                        distance != null -> formatDistance(distance)
                        player.place == null -> "нет GPS"
                        else -> ""
                    },
                    style = MeshmapTheme.type.title,
                )
                Label(formatAge(now - player.lastHeard), style = MeshmapTheme.type.caption, color = colors.textSecondary)
            }
            IconButton(Glyph.Close, "Закрыть", onDismiss)
        }
        Row(Modifier.padding(top = Space.m), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
            SwitchRow("След", player.trailOn, onTrail, Modifier.weight(1f).height(Size.touch))
            if (player.place != null) IconButton(Glyph.Locate, "Показать на карте", onWatch, primary = watching)
        }
    }
}

@Composable
internal fun MarkerSheet(
    marker: Marker,
    picture: ImageBitmap?,
    mine: Boolean,
    from: Place?,
    now: Long,
    onProlong: (minutes: Int) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MeshmapTheme.colors
    MapSheet(onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            MarkerIcon(marker, picture, 44.dp)
            Column(Modifier.weight(1f)) {
                Label(marker.name, style = MeshmapTheme.type.title)
                if (from != null) {
                    Label(formatDistance(from.distanceTo(marker.place)), style = MeshmapTheme.type.caption, color = colors.textSecondary)
                }
            }
            if (mine) IconButton(Glyph.Trash, "Убрать метку", onRemove, danger = true)
            IconButton(Glyph.Close, "Закрыть", onDismiss)
        }
        Row(Modifier.fillMaxWidth().padding(top = Space.s), Arrangement.spacedBy(Space.m)) {
            Label(if (mine) "Вы" else marker.authorCallsign ?: "Без позывного", Modifier.weight(1f), MeshmapTheme.type.strong)
            Label(formatAge(now - marker.createdAt), color = colors.textSecondary)
        }
        TimeLeft(marker, now)
        Row(Modifier.fillMaxWidth().padding(top = Space.l), Arrangement.spacedBy(Space.s)) {
            PROLONG_MINUTES.forEach { minutes ->
                Box(
                    Modifier.weight(1f).height(Size.mainButton).control({ onProlong(minutes) }),
                    contentAlignment = Alignment.Center,
                ) { Label("+${lifetimeTitle(minutes)}", style = MeshmapTheme.type.button, align = TextAlign.Center) }
            }
        }
    }
}

/** Убывающая полоска: сколько осталось от последнего продления. */
@Composable
private fun TimeLeft(marker: Marker, now: Long) {
    val colors = MeshmapTheme.colors
    val shape = RoundedCornerShape(2.dp)
    val total = (marker.expiresAt - marker.prolongedAt).coerceAtLeast(1)
    val left = ((marker.expiresAt - now).toFloat() / total).coerceIn(0f, 1f)
    Box(Modifier.padding(top = Space.m).fillMaxWidth().height(8.dp).clip(shape).background(colors.pressed)) {
        Box(Modifier.fillMaxWidth(left).fillMaxHeight().clip(shape).background(colors.active))
    }
}

/** Под пальцем несколько знаков: строки такие же, как в списке «Рядом». */
@Composable
internal fun ChooseSheet(state: GameState, game: Game, targets: List<MapTarget>, onPick: (MapTarget) -> Unit, onDismiss: () -> Unit) {
    val from = state.self?.place
    MapSheet(onDismiss) {
        Column(Modifier.padding(top = if (isLandscape()) Space.xs else 0.dp), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            targets.forEach { target ->
                when (target) {
                    is MapTarget.Unit -> game.players.find { it.id == target.id }?.let { player ->
                        SquadRow(player, player.distanceFrom(from), game.captain == player.id, isMe = false, onClick = { onPick(target) })
                    }
                    is MapTarget.Group -> Unit
                    is MapTarget.Marker -> game.markers.find { it.id == target.id }?.let { marker ->
                        NearbyRow(
                            onClick = { onPick(target) },
                            leading = { MarkerIcon(marker, state.pictures[marker.picture], Size.iconLarge) },
                            title = { Label(marker.name, style = MeshmapTheme.type.strong) },
                            distance = from?.distanceTo(marker.place),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkerIcon(marker: Marker, picture: ImageBitmap?, size: Dp) {
    marker.kind?.let { Icon(Sign.of(it), size) } ?: OwnIcon(picture, size)
}

private val Marker.name: String get() = kind?.title ?: title.orEmpty().ifBlank { "Метка" }

private val PROLONG_MINUTES = listOf(5, 15, 30, 60)

internal fun lifetimeTitle(minutes: Int) = if (minutes == 60) "1 час" else "$minutes мин"
