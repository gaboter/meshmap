package app.meshmap.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.IncomingState
import app.meshmap.atlas.MapQuestion
import app.meshmap.engine.Game
import app.meshmap.engine.Server
import app.meshmap.engine.ServerCard
import app.meshmap.feature.game.GameScreen
import app.meshmap.feature.maps.MapQuestionDialog
import app.meshmap.feature.maps.MapsViewModel
import app.meshmap.feature.maps.MyMapsScreen
import app.meshmap.feature.server.LinkDialog
import app.meshmap.feature.server.LinkProblem
import app.meshmap.feature.server.LinkRequest
import app.meshmap.feature.server.ScanServerScreen
import app.meshmap.feature.server.ServerScreen
import app.meshmap.map.MapCamera
import app.meshmap.preferences.UserPreferences
import app.meshmap.server.ServerStatus
import app.meshmap.server.ServerStatus.Phase
import app.meshmap.session.GpsStatus
import app.meshmap.session.RadioStatus
import kotlinx.coroutines.flow.MutableStateFlow

private val card = ServerCard("a", "Штаб", emptyList(), "")
private val served = game.copy(server = Server(card, "", shared = true, sharedBy = game.me, waiting = 14))
private val servedCrowd = crowd.copy(server = served.server?.copy(card = card.copy(name = "Большой компьютер штаба в палатке у дороги"), sharedBy = 2))

/** Время в нём считается от нынешнего, поэтому снимок создаёт его сам, когда до него дойдёт очередь. */
private fun status(phase: Phase = Phase.Online, age: Long = 2_000, delay: Int? = 45) = System.currentTimeMillis().let { now ->
    ServerStatus(
        phase, now - 120_000, local = true, delay = delay, sentAt = now - age, receivedAt = now - age,
        sentBytes = 1_258_291, receivedBytes = 3_565_158, phones = (1L..6L).toSet(),
    )
}

private fun section(name: String, game: Game, status: (() -> ServerStatus)?, connecting: String? = null, tap: Offset? = null, request: LinkRequest? = null) =
    Shot(name, tap) {
        ServerScreen(game, remember { status?.invoke() }, connecting, {}, {}, {}, {}, {}, {})
        LinkDialog(request, {}, {}, {})
    }

@Composable
private fun Map(session: FakeSession, scale: Int = 100) {
    val model = remember { game(session, scale) }
    GameScreen(model, {}, {}, {}, {})
}

private fun map(
    name: String,
    game: Game,
    status: (() -> ServerStatus)?,
    tap: Offset? = null,
    scale: Int = 100,
    radio: RadioStatus = RadioStatus.Ready,
    gps: GpsStatus = GpsStatus.Found(14, 5.0),
) = Shot(name, tap, scale = scale) { Map(remember { FakeSession(snapshot(game), radio, gps, server = status?.invoke()) }, scale) }

/** Карты, которых на телефоне ещё нет, по одной в каждом состоянии. */
private object Incoming : IncomingMaps by IncomingMaps.None {
    override val maps = MutableStateFlow(
        listOf(
            "wargame26-1.kmz" to IncomingState.Loading(0.5f, 35L shl 10),
            "ozero_leto.kmz" to IncomingState.Queued,
            "poligon_yug.mbtiles" to IncomingState.NoLink,
            "wargame25-2.kmz" to IncomingState.Failed,
            "wargame24-3.kmz" to IncomingState.NoSpace,
            "ozero_zima.kmz" to IncomingState.Offered,
        ).map { (name, state) -> IncomingMap(name, name, 4L shl 20, onServer = true, state) },
    )
}

@Composable
private fun IncomingMapsScreen() {
    val model = remember {
        MapsViewModel(
            FakeSession(snapshot(game)), UserPreferences(MemoryStore()), FakeMaps(own = emptyList()), FakeOffline,
            FakeSearch(foundPlaces), PartOfMap, MapCamera(), Incoming,
        )
    }
    MyMapsScreen(model, {}, {}, {}, {})
}

/** Сервер отряда: раздел настроек, вопросы, плашка и сообщение на карте, карты с сервера и от бойцов. */
internal fun serverShots(landscape: Boolean): List<Shot> {
    val plate = Offset(50f, 30f)
    val off = if (landscape) Offset(600f, 360f) else Offset(160f, 440f)
    return listOf(
        section("server", game, null),
        section("server-on", served, { status() }),
        section("server-off", served, { status() }, tap = off),
        section("server-foreign", servedCrowd, { status(delay = 450) }),
        section("server-connecting", served, { status(Phase.Connecting).copy(since = System.currentTimeMillis()) }),
        section("server-working", game, null, connecting = "Штаб"),
        section("server-lost", served, { status(Phase.Lost, age = 130_000, delay = null) }),
        section("server-ask", game, null, request = LinkRequest.Connect("", "Штаб", null)),
        section("server-replace", served, { status() }, request = LinkRequest.Connect("", "База", "Штаб")),
        section("server-silent", game, null, request = LinkRequest.Failed(LinkProblem.NoAnswer, "")),
        section("server-other", game, null, request = LinkRequest.Failed(LinkProblem.OtherSquad, "")),
        Shot("server-scan") { ScanServerScreen(null, {}, {}) },
        Shot("server-scan-bad") { ScanServerScreen(LinkProblem.NoServer, {}, {}) },
        Shot("my-maps-incoming") { IncomingMapsScreen() },
        Shot("map-question") {
            Map(remember { FakeSession(snapshot(game)) })
            MapQuestionDialog(MapQuestion("a", "wargame26-1.kmz", 4L shl 20, "Кедр", fromServer = false), {}, {}, {})
        },
        map("map-server", served, { status() }),
        map("map-server-nearby", served, { status() }, plate),
        map("map-server-lost", servedCrowd, { status(Phase.Lost) }, plate),
        map("map-server-large", served, { status() }, plate, scale = 130),
        map("map-locked", game.copy(lockedOut = true), null, radio = RadioStatus.Off, gps = GpsStatus.Off),
        Shot("map-server-news") {
            val session = remember { FakeSession(snapshot(game), server = status()) }
            LaunchedEffect(Unit) {
                (session.snapshot as MutableStateFlow).value = snapshot(served.copy(server = served.server?.copy(sharedBy = 2)))
            }
            Map(session)
        },
    )
}
