package app.meshmap.feature.game

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMap
import app.meshmap.design.AllyIcon
import app.meshmap.design.Glyph
import app.meshmap.design.Icon
import app.meshmap.design.Label
import app.meshmap.design.MeIcon
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.ProgressStrip
import app.meshmap.design.ServerIcon
import app.meshmap.design.ServerRow
import app.meshmap.design.Sign
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.VitalsIcon
import app.meshmap.design.WideButton
import app.meshmap.design.control
import app.meshmap.design.distanceTo
import app.meshmap.design.floating
import app.meshmap.design.formatDistance
import app.meshmap.design.raised
import app.meshmap.design.rememberClock
import app.meshmap.engine.Game
import app.meshmap.engine.LinkState
import app.meshmap.engine.Place
import app.meshmap.engine.Player
import app.meshmap.engine.Vitals
import app.meshmap.map.downloadNote
import app.meshmap.map.mainDownload
import app.meshmap.map.progress
import app.meshmap.server.ServerQuality
import app.meshmap.server.ServerStatus
import app.meshmap.session.GpsStatus
import app.meshmap.session.RadioStatus
import app.meshmap.session.SelfPlace
import kotlinx.coroutines.flow.StateFlow

/** Точность хуже этой уже заметна на карте, метры. */
private const val WEAK_GPS_M = 15.0

/**
 * Плашка слева сверху: сколько телефонов рядом, спутников и как связь с сервером.
 *
 * Раскрывается в список отряда. Если связь или GPS не работают, вверху списка стоит кнопка, как это исправить.
 * Сама раскрывается, только когда сменился код отряда. Пока качается карта, под значками видно, как это идёт.
 */
@Composable
internal fun BoxScope.StatusPlate(
    state: GameState,
    server: StateFlow<ServerStatus?>,
    onRetryServer: () -> Unit,
    /** Карты, которые сейчас качаются. */
    downloads: List<IncomingMap>,
    onMyMaps: () -> Unit,
    gridSide: Int?,
    open: Boolean,
    onToggle: () -> Unit,
    onUnit: (Player) -> Unit,
    onScan: () -> Unit,
    onCreate: () -> Unit,
    landscape: Boolean,
) {
    val game = state.game ?: return
    val fixes = if (open) fixesFor(state) else emptyList()
    val expanded = open || game.lockedOut

    // Нажатие мимо раскрытого списка только закрывает его.
    if (open) Box(Modifier.fillMaxSize().clickable(null, null, onClick = onToggle))

    val twoColumns = landscape && open && !game.solo
    Column(
        Modifier.align(Alignment.TopStart)
            // Не заходит на главные кнопки внизу и на настройки справа.
            .padding(end = if (landscape) Size.wideButton + Space.m else Size.touch + Space.s, bottom = Size.mainButton + Space.m)
            .floating().animateContentSize()
            .then(if (twoColumns) Modifier.fillMaxWidth() else if (expanded || downloads.isNotEmpty()) Modifier.width(297.dp) else Modifier),
    ) {
        Counters(state, server, gridSide, onToggle)
        downloads.mainDownload()?.let { DownloadRow(it, others = downloads.size - 1, onMyMaps) }
        if (expanded) {
            val inside = Modifier.padding(start = 7.dp, end = 7.dp, bottom = 7.dp)
            val troubles: (@Composable () -> Unit)? = if (game.lockedOut || fixes.isNotEmpty()) {
                { Troubles(game.lockedOut, onScan, fixes, inRow = twoColumns) }
            } else {
                null
            }
            if (open && !game.solo) {
                Squad(game, server, onRetryServer, state.self, onUnit, columns = if (twoColumns) 2 else 1, inside, troubles)
            } else {
                Column(inside.verticalScroll(rememberScrollState()), Arrangement.spacedBy(Space.s)) {
                    troubles?.invoke()
                    if (open) {
                        WideButton("Сканировать код отряда", onScan, glyph = Glyph.Code, primary = true, large = true)
                        WideButton("Создать отряд", onCreate, glyph = Glyph.Plus, large = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(map: IncomingMap, others: Int, onClick: () -> Unit) {
    Box(Modifier.padding(start = 7.dp, end = 7.dp, bottom = 7.dp).control(onClick)) {
        Column(Modifier.fillMaxWidth().padding(start = Space.m, top = Space.s, end = Space.m, bottom = Space.m)) {
            Label(if (others > 0) "${map.name} и ещё $others" else map.name, style = MeshmapTheme.type.strong)
            Label(map.downloadNote.orEmpty(), style = MeshmapTheme.type.caption, color = MeshmapTheme.colors.textSecondary)
        }
        ProgressStrip(map.progress, Modifier.align(Alignment.BottomStart))
    }
}

/** Что мешает игре и как это исправить. На невысоком экране листается вместе со списком. */
@Composable
private fun Troubles(lockedOut: Boolean, onScan: () -> Unit, fixes: List<Fix>, inRow: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (lockedOut) LockedOut(onScan)
        if (inRow) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) { fixes.forEach { FixButton(it, Modifier.weight(1f)) } }
        } else {
            fixes.forEach { FixButton(it) }
        }
    }
}

@Composable
private fun FixButton(fix: Fix, modifier: Modifier = Modifier) =
    WideButton(fix.text, fix.action, modifier, fix.glyph, primary = true, large = true)

private class Fix(val text: String, val glyph: Glyph, val action: () -> Unit)

@Composable
private fun fixesFor(state: GameState): List<Fix> {
    val controls = LocalDeviceControls.current
    val solo = state.game?.solo == true
    return buildList {
        when (state.radio.takeUnless { solo }) {
            RadioStatus.Off -> add(Fix("Включить Bluetooth", Glyph.Bluetooth, controls::enableBluetooth))
            RadioStatus.Denied -> add(Fix("Разрешить Bluetooth", Glyph.Bluetooth, controls::enableBluetooth))
            else -> Unit
        }
        when (state.gps) {
            GpsStatus.Off -> add(Fix("Включить GPS", Glyph.Gps, controls::enableGps))
            GpsStatus.Denied -> add(Fix("Разрешить GPS", Glyph.Gps, controls::enableGps))
            else -> if (!controls.worksInBackground) add(Fix("Разрешить GPS в фоне", Glyph.Gps, controls::allowBackground))
        }
    }
}

/** Капитан сменил код, а мне новый не прислали. */
@Composable
private fun LockedOut(onScan: () -> Unit) {
    Label(
        "Код отряда сменился, попросите у своих новый",
        Modifier.padding(horizontal = Space.m, vertical = Space.s),
        MeshmapTheme.type.strong,
        maxLines = 3,
    )
    WideButton("Сканировать код отряда", onScan, primary = true)
}

@Composable
private fun Counters(state: GameState, server: StateFlow<ServerStatus?>, gridSide: Int?, onToggle: () -> Unit) {
    val links = state.game?.others.orEmpty().mapNotNull { it.link }
    val (linkSign, linkCount) = when {
        state.game?.solo == true -> Sign.LinkNone to 0
        state.radio != RadioStatus.Ready -> Sign.LinkOff to null
        links.isEmpty() -> Sign.LinkNone to 0
        links.any { it == LinkState.Good } -> Sign.LinkGood to links.size
        else -> Sign.LinkWeak to links.size
    }
    val (gpsSign, satellites) = when (val gps = state.gps) {
        GpsStatus.Off, GpsStatus.Denied -> Sign.GpsOff to null
        is GpsStatus.Searching -> Sign.GpsNone to gps.satellites
        is GpsStatus.Found -> (if (gps.accuracy > WEAK_GPS_M) Sign.GpsWeak else Sign.GpsGood) to gps.satellites
    }
    // При крупном интерфейсе всё в одну строку не помещается.
    FlowRow(
        Modifier.clickable(onClick = onToggle).heightIn(min = 40.dp).padding(horizontal = Space.s, vertical = Space.xs)
            .semantics { contentDescription = "Телефонов рядом: ${linkCount ?: 0}, спутников: ${satellites ?: 0}" },
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalArrangement = Arrangement.spacedBy(Space.xs, Alignment.CenterVertically),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Counter(linkSign, linkCount)
        Counter(gpsSign, satellites)
        if (state.game?.server != null) ServerSign(server)
        if (gridSide != null) GridSide(gridSide)
    }
}

/** Состояние связи меняется с каждым пакетом, поэтому читается только здесь и в строке списка. */
@Composable
private fun ServerSign(server: StateFlow<ServerStatus?>) {
    val status = server.collectAsStateWithLifecycle().value ?: return
    val now by rememberClock()
    ServerIcon(status, now, Modifier.semantics { contentDescription = if (status.quality(now) == ServerQuality.None) "Сервера нет" else "Сервер на связи" })
}

@Composable
private fun Counter(sign: Sign, count: Int?) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(sign, Size.icon)
        if (count != null) Label("$count", style = MeshmapTheme.type.caption)
    }
}

/** Сторона одного квадрата сетки. */
@Composable
private fun GridSide(meters: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Glyph.GridSide)
        Label(formatDistance(meters.toDouble()), style = MeshmapTheme.type.caption)
    }
}

/** Сверху сервер, потом я, дальше остальные по расстоянию. Те, до кого расстояние неизвестно, в конце. */
@Composable
private fun Squad(
    game: Game,
    server: StateFlow<ServerStatus?>,
    onRetryServer: () -> Unit,
    self: SelfPlace?,
    onUnit: (Player) -> Unit,
    columns: Int,
    modifier: Modifier,
    /** Стоит над списком. */
    top: (@Composable () -> Unit)?,
) {
    val from = self?.place
    val others = remember(game.players, from) {
        game.others.map { it to it.distanceFrom(from) }.sortedBy { (_, distance) -> distance ?: Double.MAX_VALUE }
    }
    LazyVerticalGrid(
        GridCells.Fixed(columns),
        modifier,
        verticalArrangement = Arrangement.spacedBy(Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        if (top != null) item(span = { GridItemSpan(maxLineSpan) }) { top() }
        game.server?.let { item(key = it.card.id, span = { GridItemSpan(maxLineSpan) }) { NearbyServer(it.card.name, server, onRetryServer) } }
        game.self?.let { me -> item(key = me.id) { MyRow(me, live = self?.live == true, captain = game.captain == me.id) } }
        items(others, key = { (player, _) -> player.id }) { (player, distance) ->
            SquadRow(player, distance, game.captain == player.id, onClick = { onUnit(player) })
        }
    }
}

@Composable
private fun NearbyServer(name: String, server: StateFlow<ServerStatus?>, onRetry: () -> Unit) {
    val status = server.collectAsStateWithLifecycle().value ?: return
    val now by rememberClock()
    ServerRow(name, status, now, minHeight = ROW, onRetry = onRetry)
}

@Composable
private fun MyRow(me: Player, live: Boolean, captain: Boolean) = NearbyRow(
    onClick = null,
    leading = { MeIcon(MeshmapTheme.colors.self, me.vitals, hollow = !live) },
    title = { SquadName(me, captain) },
    distance = null,
)

@Composable
internal fun SquadRow(player: Player, distance: Double?, captain: Boolean, onClick: () -> Unit) = NearbyRow(
    onClick = onClick,
    leading = { UnitIcon(player) },
    title = { SquadName(player, captain) },
    distance = distance,
    trailing = { Box(Modifier.size(Size.iconLarge)) { player.link?.let { Icon(Sign.of(it)) } } },
)

@Composable
private fun SquadName(player: Player, captain: Boolean) {
    if (captain) Icon(Glyph.Captain, modifier = Modifier.semantics { contentDescription = "Капитан" })
    Label(player.name, style = MeshmapTheme.type.strong)
}

/** Тот же знак бойца, что на карте. */
@Composable
internal fun UnitIcon(player: Player, size: Dp = Size.iconLarge) {
    val now by rememberClock()
    if (player.vitals == Vitals.Alive) AllyIcon(player.paint, hollow = player.isOld(now), size) else VitalsIcon(player.vitals, size)
}

/** Знак, название и расстояние. */
@Composable
internal fun NearbyRow(
    onClick: (() -> Unit)?,
    leading: @Composable () -> Unit,
    title: @Composable RowScope.() -> Unit,
    distance: Double?,
    trailing: @Composable () -> Unit = {},
) {
    val base = if (onClick != null) Modifier.control(onClick) else Modifier.raised()
    Row(
        base.fillMaxWidth().height(ROW).padding(horizontal = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterVertically, title)
        if (distance != null) Label(formatDistance(distance), style = MeshmapTheme.type.strong)
        trailing()
    }
}

private val ROW = 48.dp

/** Профиль с позывным мог ещё не дойти. */
internal val Player.name: String get() = callsign?.takeIf { it.isNotBlank() } ?: "Без позывного"

internal fun Player.distanceFrom(from: Place?): Double? = place?.let { from?.distanceTo(it) }
