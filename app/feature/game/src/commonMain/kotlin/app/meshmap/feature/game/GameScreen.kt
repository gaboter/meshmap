package app.meshmap.feature.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.distanceTo
import app.meshmap.design.rememberClock
import app.meshmap.engine.Game
import app.meshmap.engine.Place
import app.meshmap.engine.Vitals
import app.meshmap.geo.Bounds
import app.meshmap.map.MapCamera
import app.meshmap.map.Follow
import app.meshmap.map.MapSelf
import app.meshmap.map.MapSurface
import app.meshmap.map.MapTarget
import app.meshmap.map.rememberGrid
import kotlinx.coroutines.delay

/** Что открыто поверх карты. Одновременно только что-то одно. */
internal sealed interface Overlay {
    data object Nearby : Overlay
    data object MyVitals : Overlay

    data class Unit(val id: Long) : Overlay
    data class Marker(val id: String) : Overlay

    /** Под пальцем оказалось несколько знаков. */
    data class Choose(val targets: List<MapTarget>) : Overlay
    data class Wheel(val place: Place, val at: Offset) : Overlay
}

/** Карта и всё, что лежит поверх неё. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
public fun GameScreen(
    model: GameViewModel,
    onSettings: () -> Unit,
    onScan: () -> Unit,
    onCreate: () -> Unit,
    onMyMaps: () -> Unit,
    /** Открыть «Моё состояние»: об этом попросили из уведомления. */
    vitalsAsked: Boolean = false,
    onVitalsShown: () -> Unit = {},
) {
    val latest by model.state.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val now by rememberClock()
    val state = remember(latest, now) { latest.copy(game = latest.game?.ahead(now)) }
    val game = state.game ?: return
    val colors = MeshmapTheme.colors
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    val close = { overlay = null }
    BackHandler(enabled = overlay != null, onBack = close)

    AskForDevices(game)
    LaunchedEffect(vitalsAsked) {
        if (vitalsAsked) {
            overlay = Overlay.MyVitals
            onVitalsShown()
        }
    }
    val turning = model.camera.follow == Follow.Heading
    LifecycleStartEffect(turning) {
        model.setCompassEnabled(turning)
        onStopOrDispose { model.setCompassEnabled(false) }
    }

    LaunchedEffect(message) {
        if (message != null) {
            delay(MESSAGE_MS)
            model.hideMessage()
        }
    }

    val selection = overlay?.place(game)
    val selected = (overlay as? Overlay.Unit)?.id
    // Пока карту не сдвинули рукой, она идёт за выбранным бойцом. Вернуть её к нему можно кнопкой в его окне.
    if (selected != null) {
        LaunchedEffect(selected, selection) { selection?.let(model.camera::keepShowing) }
    }
    // Иначе карта уедет из-под колеса, и точка для метки окажется не там, где её видно.
    if (overlay is Overlay.Wheel) {
        DisposableEffect(Unit) {
            model.camera.held = true
            onDispose { model.camera.held = false }
        }
    }
    val zoomStep by remember { derivedStateOf { model.camera.view?.let { (it.zoom * ZOOM_STEPS).toInt() } } }
    // Свежесть стрелок достаточно пересчитывать раз в несколько секунд, а круги бойцов при смене масштаба.
    val scene = remember(state, selection, selected, zoomStep, now / SCENE_STEP_MS) {
        buildScene(state, model.camera.view, selected, selection, now, colors)
    }
    val grid = rememberGrid(model.camera, state.settings.background, model.coverage)

    Box(Modifier.fillMaxSize()) {
        MapSurface(
            scene = scene.copy(grid = grid),
            camera = model.camera,
            self = state.self?.let { MapSelf(it.place, model.heading) },
            onTap = { targets ->
                val others = targets.filter { it != MapTarget.Unit(game.me) }
                val group = others.singleOrNull() as? MapTarget.Group
                val opened = if (group != null && model.camera.spread(game, group)) null else open(others.flatMap(::members))
                // Выбранного бойца отпускает только крестик, промах по карте его не сбрасывает.
                if (opened != null || overlay !is Overlay.Unit) {
                    model.camera.release()
                    overlay = opened
                }
            },
            onLongPress = { place, at -> overlay = Overlay.Wheel(place, at) },
            modifier = Modifier.fillMaxSize(),
        )
        // Под колесом меток кнопки только мешают.
        if (overlay !is Overlay.Wheel) {
            MapControls(
                state = state,
                server = model.server,
                onRetryServer = model::retryServer,
                incoming = model.incoming,
                onMyMaps = onMyMaps,
                message = message,
                camera = model.camera,
                gridSide = grid?.sideM?.takeIf { it > 0 },
                sheetOpen = overlay != null && overlay != Overlay.Nearby,
                nearbyOpen = overlay == Overlay.Nearby,
                onNearby = { overlay = if (overlay == Overlay.Nearby) null else Overlay.Nearby },
                onUnit = { player ->
                    overlay = Overlay.Unit(player.id)
                    player.place?.let(model.camera::show)
                },
                onVitals = model::setVitals,
                onSettings = onSettings,
                onScan = onScan,
                onCreate = onCreate,
            )
        }
        when (val current = overlay) {
            null, Overlay.Nearby -> Unit
            Overlay.MyVitals -> VitalsSheet(state.buttons, game.self?.vitals ?: Vitals.Alive, { model.setVitals(it); close() }, close)
            is Overlay.Choose -> ChooseSheet(state, game, current.targets, { overlay = open(listOf(it)) }, close)
            is Overlay.Wheel -> MarkerWheel(
                at = current.at,
                kit = state.kit,
                pictures = state.kitPictures,
                minutes = state.settings.markerMinutes,
                onMinutes = model::setMarkerMinutes,
                onPick = { model.placeMarker(current.place, it); close() },
                onDismiss = close,
            )
            is Overlay.Unit -> game.players.find { it.id == current.id }?.let { player ->
                UnitSheet(
                    player = player,
                    from = state.self?.place,
                    now = now,
                    watching = model.camera.watching,
                    onWatch = { player.place?.let(model.camera::show) },
                    onTrail = { on -> model.watchTrail(player.id, on) },
                    onDismiss = close,
                )
            }
            // Срок метки мог выйти, пока окно открыто: тогда окна просто нет.
            is Overlay.Marker -> game.markers.find { it.id == current.id }?.let { marker ->
                MarkerSheet(
                    marker = marker,
                    picture = state.pictures[marker.picture],
                    mine = marker.author == game.me,
                    from = state.self?.place,
                    now = now,
                    onProlong = { model.prolong(marker, it) },
                    onRemove = { model.removeMarker(marker); close() },
                    onDismiss = close,
                )
            }
        }
    }
}

/** Один раз при входе в игру спрашиваем разрешения и просим включить нужное. */
@Composable
private fun AskForDevices(game: Game) {
    val controls = LocalDeviceControls.current
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!asked) {
            asked = true
            controls.prepare(withBluetooth = !game.solo)
        }
    }
}

private fun open(targets: List<MapTarget>): Overlay? = when (targets.size) {
    0 -> null
    1 -> when (val target = targets.single()) {
        is MapTarget.Unit -> Overlay.Unit(target.id)
        is MapTarget.Marker -> Overlay.Marker(target.id)
        is MapTarget.Group -> Overlay.Choose(members(target))
    }
    else -> Overlay.Choose(targets)
}

private fun members(target: MapTarget): List<MapTarget> =
    if (target is MapTarget.Group) target.members.map(MapTarget::Unit) else listOf(target)

/** Приближает карту так, чтобы круг распался на бойцов. `false`, если они стоят в одной точке. */
private fun MapCamera.spread(game: Game, group: MapTarget.Group): Boolean {
    val bounds = Bounds.of(game.players.filter { it.id in group.members }.mapNotNull { it.place }) ?: return false
    if (Place(bounds.south, bounds.west).distanceTo(Place(bounds.north, bounds.east)) < SAME_POINT_M) return false
    fit(bounds)
    return true
}

private fun Overlay.place(game: Game): Place? = when (this) {
    is Overlay.Unit -> game.players.find { it.id == id }?.place
    is Overlay.Marker -> game.markers.find { it.id == id }?.place
    is Overlay.Wheel -> place
    else -> null
}

private const val MESSAGE_MS = 5_000L
private const val SCENE_STEP_MS = 5_000
private const val ZOOM_STEPS = 4

/** Ближе этого друг к другу бойцы не разойдутся и на самом крупном масштабе. */
private const val SAME_POINT_M = 12.0
