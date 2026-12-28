package app.meshmap.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.meshmap.atlas.Adding
import app.meshmap.atlas.AddingFailure
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.IncomingState
import app.meshmap.atlas.MapMove
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.SearchResult
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Game
import app.meshmap.engine.Marker
import app.meshmap.engine.Place
import app.meshmap.engine.Recording
import app.meshmap.engine.Snapshot
import app.meshmap.engine.Vitals
import app.meshmap.feature.game.ButtonPlacesScreen
import app.meshmap.feature.game.DeviceControls
import app.meshmap.feature.game.GameScreen
import app.meshmap.feature.game.GameViewModel
import app.meshmap.feature.game.LocalDeviceControls
import app.meshmap.feature.maps.AddMapScreen
import app.meshmap.feature.maps.FindRegionScreen
import app.meshmap.feature.maps.MapsScreen
import app.meshmap.feature.maps.MapsViewModel
import app.meshmap.feature.maps.MoveMapScreen
import app.meshmap.feature.maps.MyMapsScreen
import app.meshmap.feature.maps.OfflineMapsScreen
import app.meshmap.feature.maps.PickRegionScreen
import app.meshmap.feature.maps.PlacePictureScreen
import app.meshmap.feature.maps.SaveMapScreen
import app.meshmap.feature.settings.Section
import app.meshmap.feature.settings.SectionNotes
import app.meshmap.feature.settings.SettingsFrame
import app.meshmap.feature.tracks.TrackScreen
import app.meshmap.feature.tracks.TracksScreen
import app.meshmap.feature.tracks.TracksViewModel
import app.meshmap.geo.TileSource
import app.meshmap.geo.Viewport
import app.meshmap.map.Follow
import app.meshmap.map.MapCamera
import app.meshmap.preferences.ButtonPlaces
import app.meshmap.preferences.Spot
import app.meshmap.preferences.ThemeChoice
import app.meshmap.preferences.UserPreferences
import app.meshmap.preferences.UserSettings
import app.meshmap.session.GpsStatus
import app.meshmap.session.RadioStatus
import app.meshmap.session.SelfPlace
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat

/** Один экран и касания, которые надо сделать перед снимком, в точках макета. */
internal class Shot(
    val name: String,
    val tap: Offset? = null,
    val hold: Offset? = null,
    val scale: Int = 100,
    /** Второе касание, после [tap]. */
    val then: Offset? = null,
    /** Строка, которую сдвигают влево раньше всех касаний. */
    val swipe: Offset? = null,
    /** Откуда и куда тащат, удержав палец. На снимке он ещё не отпущен. */
    val drag: Pair<Offset, Offset>? = null,
    /** Список, который перед снимком пролистывают до конца. */
    val scroll: Offset? = null,
    /** Разрешила ли система работать в фоне. */
    val background: Boolean = true,
    val content: @Composable () -> Unit,
)

private const val DENSITY = 2f
private const val FRAME_NS = 16_000_000L

private val nothing = {}

private fun map(
    name: String,
    session: FakeSession = FakeSession(snapshot(game)),
    tap: Offset? = null,
    hold: Offset? = null,
    scale: Int = 100,
    then: Offset? = null,
    camera: MapCamera = MapCamera(),
    incoming: IncomingMaps = IncomingMaps.None,
    background: Boolean = true,
    places: ButtonPlaces = ButtonPlaces(),
): Shot {
    val model = game(session, scale, camera, incoming, places)
    return Shot(name, tap, hold, scale, then, background = background) { GameScreen(model, nothing, nothing, nothing, nothing) }
}

internal fun game(
    session: FakeSession,
    scale: Int = 100,
    camera: MapCamera = MapCamera(),
    incoming: IncomingMaps = IncomingMaps.None,
    places: ButtonPlaces = ButtonPlaces(),
): GameViewModel {
    val preferences = UserPreferences(MemoryStore())
    runBlocking { preferences.save(UserSettings(scale, places = places)) }
    return GameViewModel(session, preferences, FakeKits, FakeMaps(), PartOfMap, camera, incoming)
}

/** Как в макетах «Своё расположение кнопок»: главные столбцом, плашка внизу слева. */
private val ownPlaces = ButtonPlaces(
    upright = (0..2).associate { "state_$it" to Spot(8f, 284f - 88 * it, fromRight = true, fromBottom = true) } +
        ("plate" to Spot(8f, 20f, fromRight = false, fromBottom = true)),
    sideways = (0..2).associate { "state_$it" to Spot(8f, 184f - 88 * it, fromRight = false, fromBottom = true) } +
        mapOf(
            "plate" to Spot(96f, 8f, fromRight = false, fromBottom = true),
            "settings" to Spot(8f, 8f, fromRight = true, fromBottom = false),
            "follow" to Spot(8f, 8f, fromRight = true, fromBottom = true),
        ),
)

/** Экран «Расположение кнопок». [drag]: кнопку тянут, но ещё не отпустили. */
private fun places(name: String, landscape: Boolean, drag: Pair<Offset, Offset>? = null, scale: Int = 100, places: ButtonPlaces = ButtonPlaces()): Shot {
    val model = game(session, scale, places = places)
    return Shot(name, scale = scale, drag = drag) { ButtonPlacesScreen(model, landscape, nothing) }
}

private val lost = SelfPlace(checkNotNull(game.self?.place), 5.0, course = 40.0, live = false)

/** Всё выключено, а место на карте последнее известное. */
private fun off(game: Game = app.meshmap.preview.game) = FakeSession(snapshot(game), RadioStatus.Off, GpsStatus.Off, self = lost)

private fun Game.me(vitals: Vitals) = copy(players = players.map { if (it.id == me) it.copy(vitals = vitals) else it })

private val session = FakeSession(snapshot(game))
private val notes = SectionNotes("Полигон.kmz", Recording(on = true), "Отряд Северный")

private fun maps(adding: Adding? = null, found: SearchResult = foundPlaces, own: List<MyMap> = FakeMaps().maps.value, session: FakeSession = app.meshmap.preview.session) = MapsViewModel(
    session, UserPreferences(MemoryStore()), FakeMaps(adding, own), FakeOffline, FakeSearch(found), PartOfMap,
    MapCamera(Follow.Off, Viewport(Place(0.0, 0.0), 15.0, 0.0, 800, 1600, 2.0)),
)

/** Карта, которую уже повернули: пальцами или вслед за телефоном. */
private fun turned(follow: Follow) = MapCamera(follow, Viewport(checkNotNull(game.self?.place), 15.6, 40.0, 800, 1600, 2.0))

/** Подгонка своей карты, которую уже уменьшили и повернули вокруг середины выдуманного мира. */
private fun moving(name: String, map: MyMap, tap: Offset? = null) = Shot(name, tap) {
    val turned = MapMove(scale = 0.9, turn = 14.0, dx = 0.0, dy = 0.0)
    val (x, y) = turned.point(0.5, 0.5)
    val move = turned.copy(dx = 0.5 - x, dy = 0.5 - y)
    val moved = map.copy(drawing = move.applyTo(map.original), move = move, opacity = 0.7f)
    MoveMapScreen(remember { maps().apply { startMoving(moved) } }, nothing)
}

private fun tracks(snapshot: Snapshot) = TracksViewModel(FakeSession(snapshot), UserPreferences(MemoryStore()), PartOfMap, FakeMaps())

/** Экран настроек рядом с разделами, если есть место. */
private fun section(
    name: String,
    section: Section,
    tap: Offset? = null,
    hold: Offset? = null,
    swipe: Offset? = null,
    content: @Composable () -> Unit,
) = Shot(name, tap, hold, swipe = swipe) { SettingsFrame(section, notes, {}, {}, nothing, nothing, nothing, content) }

private fun newShots(landscape: Boolean): List<Shot> {
    val button = if (landscape) Offset(730f, 345f) else Offset(200f, 795f)
    val row = if (landscape) Offset(500f, 50f) else Offset(160f, 140f)
    val region = if (landscape) Offset(500f, 170f) else Offset(160f, 545f)
    val track = if (landscape) Offset(650f, 130f) else Offset(160f, 415f)
    val delete = if (landscape) Offset(790f, 50f) else Offset(340f, 140f)
    val layers = if (landscape) Offset(830f, 45f) else Offset(350f, 45f)
    val recording = snapshot(game.copy(trailsOn = true)).copy(recording = Recording(true, false, now - 134 * 60_000L, 5_800.0), tracks = tracks)
    return listOf(
        section("maps", Section.Maps) { MapsScreen(TileSource.Map, FakeMaps().maps.value, FakeOffline.regions.value, {}, nothing, nothing, nothing) },
        section("my-maps", Section.Maps) { MyMapsScreen(remember { maps() }, nothing, nothing, nothing, nothing) },
        section("my-maps-sheet", Section.Maps, tap = row) { MyMapsScreen(remember { maps() }, nothing, nothing, nothing, nothing) },
        section("my-maps-no-bluetooth", Section.Maps) {
            MyMapsScreen(remember { maps(session = off()).apply { shareWithSquad(FakeMaps().maps.value.first()) } }, nothing, nothing, nothing, nothing)
        },
        section("my-maps-swiped", Section.Maps, swipe = row) { MyMapsScreen(remember { maps() }, nothing, nothing, nothing, nothing) },
        section("my-maps-delete", Section.Maps, swipe = row, tap = delete) { MyMapsScreen(remember { maps() }, nothing, nothing, nothing, nothing) },
        section("my-maps-empty", Section.Maps) { MyMapsScreen(remember { maps(own = emptyList()) }, nothing, nothing, nothing, nothing) },
        section("my-maps-adding", Section.Maps) {
            MyMapsScreen(remember { maps(Adding.Working("poligon.kmz", 0.4f)) }, nothing, nothing, nothing, nothing)
        },
        section("my-maps-failed", Section.Maps) {
            MyMapsScreen(remember { maps(Adding.Failed("карта.rmap", AddingFailure.UnknownFormat)) }, nothing, nothing, nothing, nothing)
        },
        section("my-maps-space", Section.Maps) {
            MyMapsScreen(remember { maps(Adding.Failed("poligon.kmz", AddingFailure.NoSpace)) }, nothing, nothing, nothing, nothing)
        },
        moving("move-map", FakeMaps().maps.value[0]),
        moving("move-map-layers", FakeMaps().maps.value[0], tap = layers),
        moving("move-map-lines", linesMap),
        section("add-map", Section.Maps) { AddMapScreen(maps(), nothing, nothing, nothing) },
        Shot("place") { PlacePictureScreen(remember { maps() }, nothing, nothing) },
        Shot("placed", tap = button) { PlacePictureScreen(remember { maps().apply { startDraft(NoFile) {} } }, nothing, nothing) },
        Shot("save-map") { SaveMapScreen(maps(), nothing, nothing) },
        section("offline", Section.Maps) { OfflineMapsScreen(maps(), nothing, nothing, nothing) },
        section("offline-swiped", Section.Maps, swipe = region) { OfflineMapsScreen(remember { maps() }, nothing, nothing, nothing) },
        section("offline-delete", Section.Maps, swipe = region, tap = region.copy(x = delete.x)) {
            OfflineMapsScreen(remember { maps() }, nothing, nothing, nothing)
        },
        section("offline-sheet", Section.Maps, tap = region) { OfflineMapsScreen(remember { maps() }, nothing, nothing, nothing) },
        Shot("find-region") { FindRegionScreen(remember { maps().apply { find("Приоз") } }, nothing, nothing, nothing) },
        Shot("find-offline") { FindRegionScreen(remember { maps(found = SearchResult.NoInternet).apply { find("Приоз") } }, nothing, nothing, nothing) },
        Shot("pick-region") { PickRegionScreen(remember { maps() }, nothing, nothing) },
        section("tracks", Section.Tracks) { TracksScreen(remember { tracks(recording) }, {}, nothing) },
        section("tracks-swiped", Section.Tracks, swipe = track) { TracksScreen(remember { tracks(recording) }, {}, nothing) },
        section("tracks-delete", Section.Tracks, swipe = track, tap = track.copy(x = delete.x)) {
            TracksScreen(remember { tracks(recording) }, {}, nothing)
        },
        section("tracks-empty", Section.Tracks) { TracksScreen(remember { tracks(snapshot(solo)) }, {}, nothing) },
        section("tracks-failed", Section.Tracks) {
            TracksScreen(remember { tracks(recording.copy(recording = Recording(on = true, failed = true))) }, {}, nothing)
        },
        Shot("track", tap = if (landscape) Offset(560f, 335f) else Offset(300f, 670f)) {
            TrackScreen(remember { tracks(recording) }, tracks[0], nothing)
        },
        Shot("track-layers", tap = layers) { TrackScreen(remember { tracks(recording) }, tracks[0], nothing) },
    )
}

/** Окно метки: моей, чужой и с самыми длинными строками. */
private fun markerSheets(landscape: Boolean): List<Shot> {
    val mine = checkNotNull(game.markers.find { it.author == game.me })
    val long = mine.copy(author = 3, authorCallsign = "Очень длинный позывной", kind = null, title = "Запасная точка сбора у старой водонапорной башни", expiresAt = now + 81 * 60_000L)
    val at = Offset(if (landscape) 437f else 197f, if (landscape) 197f else 426f)
    fun shot(name: String, marker: Marker, scale: Int = 100) = map(
        name, FakeSession(snapshot(game.copy(markers = listOf(marker)))), at, scale = scale,
        camera = MapCamera(Follow.Off, Viewport(marker.place, 15.6, 0.0, 800, 1600, 2.0)),
    )
    return listOf(
        shot("marker-mine", mine),
        shot("marker-other", mine.copy(author = 3, authorCallsign = "Лис", expiresAt = now + 37 * 60_000L)),
        shot("marker-long", long),
        shot("marker-long-large", long, scale = 130),
        shot("marker-last-minute", mine.copy(expiresAt = System.currentTimeMillis() + 300_000L)),
    )
}

private fun shots(landscape: Boolean): List<Shot> {
    val plate = Offset(50f, 60f - 30f)
    val state = if (landscape) Offset(825f, 250f) else Offset(136f, 790f)
    val center = if (landscape) Offset(300f, 200f) else Offset(200f, 330f)
    return listOf(
        map("map"),
        map("map-nearby", tap = plate),
        map("map-download", incoming = Downloading),
        map("map-download-open", tap = plate, incoming = Downloading),
        map("map-crowd", FakeSession(snapshot(crowd)), plate),
        map("map-colors", FakeSession(snapshot(palette))),
        map("map-off", off()),
        map("map-off-open", off(), plate),
        map("map-off-large", off(), plate, scale = 130),
        map("map-off-crowd", off(crowd), plate),
        map("map-off-locked", off(game.copy(lockedOut = true)), plate),
        map("map-off-solo", off(solo), plate),
        map("map-denied-open", FakeSession(snapshot(game), RadioStatus.Denied, GpsStatus.Denied, self = lost), plate),
        map("map-gps-off-open", FakeSession(snapshot(game), gps = GpsStatus.Off, self = lost), plate),
        map("map-background-open", tap = plate, background = false),
        map("map-background-solo", FakeSession(snapshot(solo)), plate, background = false),
        map("map-me-wounded", FakeSession(snapshot(game.me(Vitals.Wounded)))),
        map("map-me-dead", FakeSession(snapshot(game.me(Vitals.Dead))), plate),
        map("map-me-wounded-lost", FakeSession(snapshot(game.me(Vitals.Wounded)), gps = GpsStatus.Searching(0), self = lost), plate),
        map("map-me-dead-lost", FakeSession(snapshot(game.me(Vitals.Dead)), gps = GpsStatus.Searching(0), self = lost)),
        map("map-wounded", tap = plate, then = Offset(100f, 305f)),
        map("map-dead", tap = plate, then = Offset(100f, 130f)),
        map("map-solo", FakeSession(snapshot(solo)), plate),
        map("map-resting", tap = state),
        map("map-many", FakeSession(snapshot(game.me(rest), manyButtons))),
        map("map-no-buttons", FakeSession(snapshot(game, emptyList()))),
        map("map-places", places = ownPlaces),
        map("map-places-large", scale = 130, places = ownPlaces),
        map("map-places-open", tap = if (landscape) Offset(120f, 365f) else Offset(40f, 810f), places = ownPlaces),
        places("places", landscape),
        places("places-drag", landscape, drag = if (landscape) Offset(825f, 130f) to Offset(45f, 220f) else Offset(224f, 790f) to Offset(340f, 700f)),
        places("places-own", landscape, places = ownPlaces),
        places("places-large", landscape, scale = 130),
        map("map-wheel", hold = center),
        map("map-wheel-edge", hold = Offset(20f, 120f)),
        map("map-large", tap = plate, scale = 130),
        map("map-turned", camera = turned(Follow.Off)),
        map("map-heading", camera = turned(Follow.Heading)),
    ) + markerSheets(landscape) + newShots(landscape) + squadShots(landscape) + componentShots() + serverShots(landscape)
}

/** Рисует экраны в `build/screens`. Светлая тема с окончанием `-day`. Можно назвать нужные: `gradlew :preview:run --args="map entry"`. */
/**
 * Без слов рисует всё. Слова сужают: названия экранов, `upright` или `wide`, `dark` или `light`,
 * а `small` берёт размер макетов вместо размера Poco: нажатия в таких снимках могут не попасть.
 */
fun main(args: Array<String>) = runBlocking(Dispatchers.Main) {
    val folder = File("build/screens").apply { mkdirs() }
    val words = args.toMutableSet()
    val small = words.remove("small")
    val (long, short) = if (small) 800 to 360 else 873 to 393
    val upright = View("upright", if (small) "-small" else "", short, if (small) long else 851, landscape = false)
    val wide = View("wide", if (small) "-small-wide" else "-wide", long, short, landscape = true)
    val views = listOf(upright, wide).filter { words.remove(it.word) }.ifEmpty { listOf(upright, wide) }
    val themes = listOf("dark" to ThemeChoice.Dark, "light" to ThemeChoice.Light).let { all ->
        all.filter { words.remove(it.first) }.ifEmpty { all }.map { it.second }
    }
    for (view in views) for (theme in themes) {
        val ending = view.suffix + if (theme == ThemeChoice.Light) "-day" else ""
        shots(view.landscape).filter { words.isEmpty() || it.name in words }
            .forEach { File(folder, "${it.name}$ending.png").writeBytes(render(it, theme, view.width, view.height)) }
    }
}

private class View(val word: String, val suffix: String, val width: Int, val height: Int, val landscape: Boolean)

private suspend fun render(shot: Shot, theme: ThemeChoice, width: Int, height: Int): ByteArray {
    val scene = ImageComposeScene((width * DENSITY).toInt(), (height * DENSITY).toInt(), Density(DENSITY)) {
        CompositionLocalProvider(LocalLifecycleOwner provides AlwaysResumed, LocalDeviceControls provides NoDevices(worksInBackground = shot.background)) {
            MeshmapTheme(UserSettings(shot.scale, theme)) { shot.content() }
        }
    }
    var time = 0L
    suspend fun run(frames: Int) = repeat(frames) {
        scene.render(time)
        time += FRAME_NS
        delay(1)
    }
    try {
        run(frames = 20)
        shot.swipe?.let {
            scene.sendPointerEvent(PointerEventType.Press, it * DENSITY)
            for (step in 1..10) {
                scene.sendPointerEvent(PointerEventType.Move, (it - Offset(step * 15f, 0f)) * DENSITY)
                run(frames = 1)
            }
            scene.sendPointerEvent(PointerEventType.Release, (it - Offset(150f, 0f)) * DENSITY)
            run(frames = 40)
        }
        listOfNotNull(shot.tap, shot.then).forEach {
            scene.sendPointerEvent(PointerEventType.Press, it * DENSITY)
            run(frames = 2)
            scene.sendPointerEvent(PointerEventType.Release, it * DENSITY)
            run(frames = 40)
        }
        shot.hold?.let {
            scene.sendPointerEvent(PointerEventType.Press, it * DENSITY)
            delay(700)
            run(frames = 20)
            scene.sendPointerEvent(PointerEventType.Release, it * DENSITY)
            run(frames = 10)
        }
        shot.scroll?.let {
            scene.sendPointerEvent(PointerEventType.Scroll, it * DENSITY, scrollDelta = Offset(0f, 100f))
            run(frames = 60)
        }
        shot.drag?.let { (from, to) ->
            scene.sendPointerEvent(PointerEventType.Press, from * DENSITY)
            delay(700)
            run(frames = 5)
            for (step in 1..10) {
                scene.sendPointerEvent(PointerEventType.Move, (from + (to - from) * (step / 10f)) * DENSITY)
                run(frames = 2)
            }
        }
        return checkNotNull(scene.render(time).encodeToData(EncodedImageFormat.PNG)).bytes
    } finally {
        scene.close()
    }
}

internal object AlwaysResumed : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
}

/** Одна карта качается, вторая ждёт. */
private object Downloading : IncomingMaps by IncomingMaps.None {
    override val maps = MutableStateFlow(
        listOf(
            IncomingMap("a", "Полигон, западная сторона с постройками.kmz", 4L shl 20, onServer = true, IncomingState.Loading(0.45f, 780L shl 10)),
            IncomingMap("b", "Лес.kmz", 1L shl 20, onServer = true, IncomingState.Queued),
        ),
    )
}

internal class NoDevices(override val worksInBackground: Boolean) : DeviceControls {
    override fun enableBluetooth() = Unit
    override fun enableGps() = Unit
    override fun allowBackground() = Unit
    override fun holdScreen(landscape: Boolean?) = Unit
    override fun prepare(withBluetooth: Boolean) = Unit
}
