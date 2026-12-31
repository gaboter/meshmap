package app.meshmap.shell

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.meshmap.atlas.IncomingState
import app.meshmap.design.LocalToMap
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Size
import app.meshmap.design.VitalsIcon
import app.meshmap.design.isLandscape
import app.meshmap.engine.Game
import app.meshmap.engine.Snapshot
import app.meshmap.feature.entry.CallsignScreen
import app.meshmap.feature.entry.CreateSquadScreen
import app.meshmap.feature.entry.EntryScreen
import app.meshmap.feature.entry.EntryViewModel
import app.meshmap.feature.entry.FirstLaunchScreen
import app.meshmap.feature.entry.ScanScreen
import app.meshmap.feature.entry.SquadsScreen
import app.meshmap.feature.game.ButtonPlacesScreen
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
import app.meshmap.feature.maps.shownTitle
import app.meshmap.feature.markers.AddMarkerScreen
import app.meshmap.feature.markers.DeleteMarkersScreen
import app.meshmap.feature.markers.MarkersScreen
import app.meshmap.feature.markers.MarkersViewModel
import app.meshmap.feature.markers.NewMarkerScreen
import app.meshmap.feature.markers.OpenedKitScreen
import app.meshmap.feature.markers.ShareMarkersScreen
import app.meshmap.feature.server.LinkDialog
import app.meshmap.feature.server.LinkRequest
import app.meshmap.feature.server.ScanServerScreen
import app.meshmap.feature.server.ServerScreen
import app.meshmap.feature.server.ServerViewModel
import app.meshmap.feature.settings.EditButtonScreen
import app.meshmap.feature.settings.InterfaceScreen
import app.meshmap.feature.settings.OwnColorScreen
import app.meshmap.feature.settings.PaceScreen
import app.meshmap.feature.settings.PlayersScreen
import app.meshmap.feature.settings.Section
import app.meshmap.feature.settings.SectionNotes
import app.meshmap.feature.settings.SettingsFrame
import app.meshmap.feature.settings.SettingsScreen
import app.meshmap.feature.settings.SettingsViewModel
import app.meshmap.feature.settings.SquadCodeScreen
import app.meshmap.feature.settings.SquadScreen
import app.meshmap.feature.settings.UpdateViewModel
import app.meshmap.feature.settings.VitalsButtonsScreen
import app.meshmap.feature.tracks.TrackScreen
import app.meshmap.feature.tracks.TracksScreen
import app.meshmap.files.rememberFileSharer
import app.meshmap.files.rememberTextSharer
import app.meshmap.map.KeepMap
import app.meshmap.session.GameSession
import app.meshmap.session.NotificationPage
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** Куда можно перейти. */
private sealed interface Route {
    @Serializable data object Entry : Route
    @Serializable data object Callsign : Route
    @Serializable data object Scan : Route
    @Serializable data object Create : Route
    @Serializable data object Squads : Route

    @Serializable data object Map : Route
    @Serializable data object Settings : Route
    @Serializable data object Interface : Route
    @Serializable data class ButtonPlaces(val landscape: Boolean) : Route
    @Serializable data object VitalsButtons : Route
    @Serializable data object EditButton : Route
    @Serializable data object ButtonColor : Route
    @Serializable data object Squad : Route
    @Serializable data object MyColor : Route
    @Serializable data object Pace : Route
    @Serializable data object SquadCode : Route
    @Serializable data object Players : Route

    @Serializable data object Maps : Route
    @Serializable data object Server : Route
    @Serializable data object ScanServer : Route

    @Serializable data object MyMaps : Route
    @Serializable data object AddMap : Route
    @Serializable data object MoveMap : Route
    @Serializable data object PlacePicture : Route
    @Serializable data object SaveMap : Route
    @Serializable data object OfflineMaps : Route
    @Serializable data object FindRegion : Route
    @Serializable data object PickRegion : Route

    @Serializable data object Tracks : Route
    @Serializable data class Track(val id: Long) : Route

    @Serializable data object Markers : Route
    @Serializable data object AddMarker : Route
    @Serializable data object NewMarker : Route
    @Serializable data object DeleteMarkers : Route
    @Serializable data object ShareMarkers : Route
    @Serializable data object OpenedKit : Route
}

private const val FADE_MS = 150

/** Второе быстрое нажатие не открывает тот же экран ещё раз. */
private fun NavHostController.open(route: Route) = navigate(route) { launchSingleTop = true }

/** Пока экран сменяется, второе нажатие ничего не делает: иначе закроется и тот, на который возвращаемся. */
private fun NavHostController.back() {
    val settled = currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED
    if (settled && previousBackStackEntry != null) popBackStack()
}

/** Что показать, решает состояние игры: нет позывного, нет игры или игра идёт. */
@Composable
public fun MeshmapApp(session: GameSession, asked: OpenRequest?, onAnswered: () -> Unit) {
    val models = checkNotNull(LocalViewModelStoreOwner.current)
    CompositionLocalProvider(LocalAppModels provides models) { App(session, asked, onAnswered) }
}

/** Модели, общие для нескольких экранов: живут, пока открыто приложение. */
private val LocalAppModels = staticCompositionLocalOf<ViewModelStoreOwner> { error("Экран должен быть внутри MeshmapApp") }

@Composable
private fun App(session: GameSession, asked: OpenRequest?, onAnswered: () -> Unit) {
    val snapshot by session.snapshot.collectAsStateWithLifecycle()
    var justCreated by rememberSaveable { mutableStateOf(false) }

    WithNotices {
        Box(Modifier.fillMaxSize().background(MeshmapTheme.colors.window))
        val current = snapshot ?: return@WithNotices
        val game = current.game
        when {
            current.callsign == null -> {
                ExitOnSecondBack()
                FirstLaunchScreen(koinViewModel<EntryViewModel>()::setCallsign)
            }
            game == null -> EntryNavigation(current, onCreated = { justCreated = true })
            else -> key(game.id) {
                KeepMap(koinInject()) {
                    val page = (asked as? OpenRequest.Page)?.page
                    GameNavigation(current, game, justCreated, { justCreated = false }, { justCreated = true }, page, onAnswered)
                }
            }
        }
        if (current.callsign != null) OpenedLink((asked as? OpenRequest.Link)?.text, onAnswered)
    }
}

/** Код из ссылки сам ничего не делает: сначала спрашиваем игрока. */
@Composable
private fun OpenedLink(link: String?, onRead: () -> Unit) {
    val model = sharedViewModel<ServerViewModel>()
    val request by model.request.collectAsStateWithLifecycle()
    LaunchedEffect(link) {
        if (link != null) {
            model.read(link)
            onRead()
        }
    }
    LinkDialog(request, model::confirm, model::read, model::dismiss)
}

@Composable
private fun EntryNavigation(snapshot: Snapshot, onCreated: () -> Unit) {
    val navigation = rememberNavController()
    val model = koinViewModel<EntryViewModel>()
    Screens(navigation, Route.Entry) {
        composable<Route.Entry> {
            ExitOnSecondBack()
            EntryScreen(
                callsign = snapshot.callsign.orEmpty(),
                onCallsign = { navigation.open(Route.Callsign) },
                onScan = { navigation.open(Route.Scan) },
                onCreate = { navigation.open(Route.Create) },
                onSquads = { navigation.open(Route.Squads) },
                onSolo = model::openSolo,
            )
        }
        composable<Route.Callsign> {
            CallsignScreen(
                current = snapshot.callsign.orEmpty(),
                onSave = { model.setCallsign(it); navigation.back() },
                onBack = navigation::back,
            )
        }
        composable<Route.Squads> {
            SquadsScreen(snapshot.games, { model.resume(it.id) }, { model.delete(it.id) }, navigation::back)
        }
        joinScreens(navigation, onCreated)
    }
}

@Composable
private fun GameNavigation(
    snapshot: Snapshot,
    game: Game,
    showCode: Boolean,
    onCodeShown: () -> Unit,
    onCreated: () -> Unit,
    asked: NotificationPage?,
    onAnswered: () -> Unit,
) {
    val navigation = rememberNavController()
    val settings = koinViewModel<SettingsViewModel>()
    val maps by koinViewModel<MapsViewModel>().maps.collectAsStateWithLifecycle()
    val frame = SettingsFrames(
        navigation = navigation,
        notes = SectionNotes(maps.shownTitle, snapshot.recording, game.name.takeUnless { game.solo }),
        onHelp = sharedViewModel<UpdateViewModel>()::check,
        onLeaveSolo = settings::leave,
        onTurnOff = settings::turnOff,
    )
    val toMap: () -> Unit = { navigation.popBackStack<Route.Map>(inclusive = false) }
    CompositionLocalProvider(LocalToMap provides toMap) {
        Screens(navigation, Route.Map) {
            composable<Route.Map> {
                val model = koinViewModel<GameViewModel>()
                ExitOnSecondBack(model::say)
                GameScreen(
                    model = model,
                    onSettings = { navigation.open(Route.Settings) },
                    onScan = { navigation.open(Route.Scan) },
                    onCreate = { navigation.open(Route.Create) },
                    onMyMaps = { navigation.open(Route.MyMaps) },
                    vitalsAsked = asked == NotificationPage.Vitals,
                    onVitalsShown = onAnswered,
                )
            }
            composable<Route.Settings> {
                // В горизонтальном виде рядом с разделами сразу открыт первый.
                if (isLandscape()) {
                    frame.Top(Section.Maps) { back -> MapsSection(navigation, back) }
                } else {
                    SettingsScreen(frame.notes, frame.onHelp, frame::open, settings::leave, settings::turnOff, navigation::back)
                }
            }
            interfaceScreens(navigation, frame, settings, snapshot)
            squadScreens(navigation, settings, snapshot, game)
            serverScreens(navigation, game)
            mapScreens(navigation, frame)
            trackScreens(navigation, frame, snapshot)
            markerScreens(navigation, frame)
            joinScreens(navigation, onCreated)
        }
    }
    LaunchedEffect(asked) {
        if (asked == NotificationPage.Vitals) navigation.popBackStack<Route.Map>(inclusive = false)
    }
    // Игрок согласился подключить сервер: показываем, как это идёт.
    val request by sharedViewModel<ServerViewModel>().request.collectAsStateWithLifecycle()
    val connecting = request is LinkRequest.Connecting
    LaunchedEffect(connecting) {
        if (connecting && navigation.currentDestination?.hasRoute<Route.Server>() == false) {
            frame.open(Section.Squad)
            navigation.open(Route.Server)
        }
    }
    // Отряд только что создан: сразу показываем код, который надо дать остальным.
    LaunchedEffect(Unit) {
        if (showCode) {
            onCodeShown()
            navigation.open(Route.SquadCode)
        }
    }
}

/** Ставит экраны настроек рядом со списком разделов, когда для этого есть место. */
private class SettingsFrames(
    private val navigation: NavHostController,
    val notes: SectionNotes,
    val onHelp: () -> Unit,
    private val onLeaveSolo: () -> Unit,
    private val onTurnOff: () -> Unit,
) {
    fun open(section: Section) {
        val route = when (section) {
            Section.Maps -> Route.Maps
            Section.Tracks -> Route.Tracks
            Section.Markers -> Route.Markers
            Section.Squad -> Route.Squad
            Section.Interface -> Route.Interface
        }
        navigation.navigate(route) {
            popUpTo<Route.Settings>()
            launchSingleTop = true
        }
    }

    /** Сам раздел. Рядом со списком разделов «назад» ведёт сразу на карту. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun Top(section: Section, content: @Composable (back: () -> Unit) -> Unit) {
        val landscape = isLandscape()
        val back: () -> Unit = {
            if (landscape) navigation.popBackStack<Route.Map>(inclusive = false) else navigation.back()
        }
        BackHandler(enabled = landscape, onBack = back)
        Around(section, back, content)
    }

    /** Экран внутри раздела. */
    @Composable
    fun Inner(section: Section, content: @Composable (back: () -> Unit) -> Unit) =
        Around(section, { navigation.back() }, content)

    @Composable
    private fun Around(section: Section, back: () -> Unit, content: @Composable (back: () -> Unit) -> Unit) =
        SettingsFrame(section, notes, onHelp, ::open, onLeaveSolo, onTurnOff, back) { content(back) }
}

private fun NavGraphBuilder.interfaceScreens(
    navigation: NavHostController,
    frame: SettingsFrames,
    model: SettingsViewModel,
    snapshot: Snapshot,
) {
    composable<Route.Interface> {
        val settings by model.settings.collectAsStateWithLifecycle()
        frame.Top(Section.Interface) { back ->
            InterfaceScreen(
                settings = settings,
                onChange = model::save,
                onButtons = { navigation.open(Route.VitalsButtons) },
                onArrange = { landscape -> navigation.open(Route.ButtonPlaces(landscape)) },
                onShareJournal = rememberJournalSharer(),
                onBack = back,
            )
        }
    }
    composable<Route.ButtonPlaces> { entry ->
        // Модель та же, что у карты: она допишет настройки и после закрытия этого экрана.
        val map = remember(entry) { navigation.getBackStackEntry<Route.Map>() }
        val landscape = entry.toRoute<Route.ButtonPlaces>().landscape
        ButtonPlacesScreen(koinViewModel<GameViewModel>(viewModelStoreOwner = map), landscape, navigation::back)
    }
    composable<Route.VitalsButtons> {
        frame.Inner(Section.Interface) { back ->
            VitalsButtonsScreen(
                buttons = snapshot.buttons,
                current = snapshot.game?.self?.vitals?.id,
                onAdd = { model.startButton(); navigation.open(Route.EditButton) },
                onEdit = { model.startButton(it); navigation.open(Route.EditButton) },
                onRemove = model::removeButton,
                onBack = back,
            )
        }
    }
    composable<Route.EditButton> {
        val draft by model.button.collectAsStateWithLifecycle()
        EditButtonScreen(
            draft = draft,
            onChange = model::changeButton,
            removed = snapshot.removedButtons,
            onRestore = { model.restoreButton(it); navigation.back() },
            onOwnColor = { navigation.open(Route.ButtonColor) },
            onSave = { model.saveButton(); navigation.back() },
            onBack = navigation::back,
        )
    }
    composable<Route.ButtonColor> {
        val draft by model.button.collectAsStateWithLifecycle()
        OwnColorScreen(
            start = draft.paint,
            onDone = { model.changeButton(draft.copy(paint = it)); navigation.back() },
            onBack = navigation::back,
            sample = { VitalsIcon(draft.look(it), Size.iconMain) },
        )
    }
}

/** Эти экраны и в горизонтальном виде занимают всё место, без списка разделов. */
private fun NavGraphBuilder.squadScreens(navigation: NavHostController, model: SettingsViewModel, snapshot: Snapshot, game: Game) {
    composable<Route.Squad> {
        val settings by model.settings.collectAsStateWithLifecycle()
        SquadScreen(
            game = game,
            callsign = snapshot.callsign.orEmpty(),
            settings = settings,
            server = model.server,
            onChange = model::save,
            onCode = { navigation.open(Route.SquadCode) },
            onPlayers = { navigation.open(Route.Players) },
            onCallsign = { navigation.open(Route.Callsign) },
            onOwnColor = { navigation.open(Route.MyColor) },
            onPace = { navigation.open(Route.Pace) },
            onServer = { navigation.open(Route.Server) },
            onLeave = model::leave,
            onBack = navigation::back,
        )
    }
    composable<Route.MyColor> {
        val settings by model.settings.collectAsStateWithLifecycle()
        OwnColorScreen(settings.color, { model.save(settings.copy(color = it)); navigation.back() }, navigation::back)
    }
    composable<Route.Pace> { PaceScreen(game, model::setPace, navigation::back) }
    composable<Route.SquadCode> {
        SquadCodeScreen(game, rememberTextSharer(), model::changeCode, navigation::back)
    }
    composable<Route.Players> {
        PlayersScreen(game, { model.changeCode(remove = it.id) }, navigation::back)
    }
    composable<Route.Callsign> {
        CallsignScreen(
            current = snapshot.callsign.orEmpty(),
            onSave = { model.setCallsign(it); navigation.back() },
            onBack = navigation::back,
        )
    }
}

private fun NavGraphBuilder.serverScreens(navigation: NavHostController, game: Game) {
    composable<Route.Server> {
        val model = sharedViewModel<ServerViewModel>()
        val status by model.status.collectAsStateWithLifecycle()
        val request by model.request.collectAsStateWithLifecycle()
        ServerScreen(
            game = game,
            status = status,
            connecting = (request as? LinkRequest.Connecting)?.server,
            onScan = { navigation.open(Route.ScanServer) },
            onConnect = model::connect,
            onShare = model::share,
            onRetry = model::retry,
            onDisconnect = model::disconnect,
            onBack = navigation::back,
        )
    }
    composable<Route.ScanServer> {
        val model = sharedViewModel<ServerViewModel>()
        val problem by model.scanProblem.collectAsStateWithLifecycle()
        val request by model.request.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { model.startScan() }
        // Код подошёл: вопрос о нём уже на экране.
        LaunchedEffect(request) { if (request != null) navigation.back() }
        ScanServerScreen(problem, model::scan, navigation::back)
    }
}

@Composable
private fun MapsSection(navigation: NavHostController, back: () -> Unit) {
    val model = sharedViewModel<MapsViewModel>()
    val settings by model.settings.collectAsStateWithLifecycle()
    val maps by model.maps.collectAsStateWithLifecycle()
    val regions by model.regions.collectAsStateWithLifecycle()
    val incoming by model.incoming.collectAsStateWithLifecycle()
    MapsScreen(
        background = settings.background,
        maps = maps,
        regions = regions,
        onBackground = model::setBackground,
        onMyMaps = { navigation.open(Route.MyMaps) },
        onOffline = { navigation.open(Route.OfflineMaps) },
        onBack = back,
        newOnServer = incoming.any { it.onServer && it.state == IncomingState.Offered },
    )
}

private fun NavGraphBuilder.mapScreens(navigation: NavHostController, frame: SettingsFrames) {
    val toMyMaps: () -> Unit = { navigation.popBackStack<Route.MyMaps>(inclusive = false) }
    val toOffline: () -> Unit = { navigation.popBackStack<Route.OfflineMaps>(inclusive = false) }
    val back: () -> Unit = { navigation.back() }

    composable<Route.Maps> { frame.Top(Section.Maps) { MapsSection(navigation, it) } }
    composable<Route.MyMaps> {
        val notices = LocalNotices.current
        val shared = "Карта предложена, оставайтесь рядом"
        frame.Inner(Section.Maps) {
            MyMapsScreen(
                model = sharedViewModel(),
                onAdd = { navigation.open(Route.AddMap) },
                onOpen = { navigation.popBackStack<Route.Map>(inclusive = false) },
                onMove = { navigation.open(Route.MoveMap) },
                onBack = it,
                onShared = { notices.say(shared) },
                onEnableBluetooth = LocalDeviceControls.current::enableBluetooth,
            )
        }
    }
    composable<Route.MoveMap> { MoveMapScreen(sharedViewModel(), back) }
    composable<Route.AddMap> {
        frame.Inner(Section.Maps) {
            AddMapScreen(sharedViewModel(), onFile = toMyMaps, onPicture = { navigation.open(Route.PlacePicture) }, onBack = it)
        }
    }
    composable<Route.PlacePicture> { PlacePictureScreen(sharedViewModel(), { navigation.open(Route.SaveMap) }, back) }
    composable<Route.SaveMap> { SaveMapScreen(sharedViewModel(), toMyMaps, back) }
    composable<Route.OfflineMaps> {
        frame.Inner(Section.Maps) {
            OfflineMapsScreen(
                model = sharedViewModel(),
                onSearch = { navigation.open(Route.FindRegion) },
                onPick = { navigation.open(Route.PickRegion) },
                onBack = it,
            )
        }
    }
    composable<Route.FindRegion> { FindRegionScreen(sharedViewModel(), toOffline, { navigation.open(Route.PickRegion) }, back) }
    composable<Route.PickRegion> { PickRegionScreen(sharedViewModel(), toOffline, back) }
}

private fun NavGraphBuilder.trackScreens(navigation: NavHostController, frame: SettingsFrames, snapshot: Snapshot) {
    composable<Route.Tracks> {
        frame.Top(Section.Tracks) { TracksScreen(sharedViewModel(), { track -> navigation.open(Route.Track(track.id)) }, it) }
    }
    trackScreen(navigation, snapshot)
}

/** Одну запись открывают и из списка треков, и из прошлой игры. */
private fun NavGraphBuilder.trackScreen(navigation: NavHostController, snapshot: Snapshot) {
    composable<Route.Track> { entry ->
        val id = entry.toRoute<Route.Track>().id
        // Открытая запись может продолжиться и уйти из списка, экран от этого не должен опустеть.
        val track = remember(id) { snapshot.tracks.find { it.id == id } }
        if (track != null) TrackScreen(sharedViewModel(), track, navigation::back) else LaunchedEffect(Unit) { navigation.back() }
    }
}

private fun NavGraphBuilder.markerScreens(navigation: NavHostController, frame: SettingsFrames) {
    val toMarkers: () -> Unit = { navigation.popBackStack<Route.Markers>(inclusive = false) }

    composable<Route.Markers> {
        val model = sharedViewModel<MarkersViewModel>()
        val kit by model.kit.collectAsStateWithLifecycle()
        val pictures by model.pictures.collectAsStateWithLifecycle()
        frame.Top(Section.Markers) { back ->
            MarkersScreen(
                kit = kit,
                pictures = pictures,
                onChange = model::save,
                onAdd = { navigation.open(Route.AddMarker) },
                onDelete = { navigation.open(Route.DeleteMarkers) },
                onShare = { navigation.open(Route.ShareMarkers) },
                onBack = back,
            )
        }
    }
    composable<Route.AddMarker> {
        val model = sharedViewModel<MarkersViewModel>()
        val problem by model.problem.collectAsStateWithLifecycle()
        frame.Inner(Section.Markers) { back ->
            AddMarkerScreen(
                problem = problem,
                onPicture = { file -> model.startMarker(file) { navigation.open(Route.NewMarker) } },
                onKit = { file -> model.openKit(file) { navigation.open(Route.OpenedKit) } },
                onForgetProblem = model::forgetProblem,
                onBack = back,
            )
        }
    }
    composable<Route.NewMarker> {
        val model = sharedViewModel<MarkersViewModel>()
        val draft by model.draft.collectAsStateWithLifecycle()
        draft?.let { picture ->
            NewMarkerScreen(picture, { title, cut -> model.addMarker(title, cut); toMarkers() }, navigation::back)
        }
    }
    composable<Route.DeleteMarkers> {
        val model = sharedViewModel<MarkersViewModel>()
        val kit by model.kit.collectAsStateWithLifecycle()
        val pictures by model.pictures.collectAsStateWithLifecycle()
        DeleteMarkersScreen(kit.own, pictures, { model.save(kit.delete(it)); toMarkers() }, navigation::back)
    }
    composable<Route.ShareMarkers> {
        val model = sharedViewModel<MarkersViewModel>()
        val kit by model.kit.collectAsStateWithLifecycle()
        val pictures by model.pictures.collectAsStateWithLifecycle()
        val share = rememberFileSharer()
        ShareMarkersScreen(kit.own, pictures, { model.export(it, share) }, navigation::back)
    }
    composable<Route.OpenedKit> {
        val model = sharedViewModel<MarkersViewModel>()
        val opened by model.opened.collectAsStateWithLifecycle()
        OpenedKitScreen(opened, { model.addOpened(it); toMarkers() }, navigation::back)
    }
}

/** Одна на все экраны раздела: то, что выбрали на одном, видно на следующем. */
@Composable
private inline fun <reified T : ViewModel> sharedViewModel(): T =
    koinViewModel(viewModelStoreOwner = LocalAppModels.current)

/** Войти в отряд можно и с первого экрана, и из режима «Только карта». */
private fun NavGraphBuilder.joinScreens(navigation: NavHostController, onCreated: () -> Unit) {
    composable<Route.Scan> {
        val model = koinViewModel<EntryViewModel>()
        val problem by model.problem.collectAsStateWithLifecycle()
        ScanScreen(problem, model::join, navigation::back)
    }
    composable<Route.Create> {
        val model = koinViewModel<EntryViewModel>()
        CreateSquadScreen(onCreate = { onCreated(); model.createSquad(it) }, onBack = navigation::back)
    }
}

@Composable
private fun Screens(navigation: NavHostController, start: Route, content: NavGraphBuilder.() -> Unit) {
    NavHost(
        navController = navigation,
        startDestination = start,
        modifier = Modifier.fillMaxSize(),
        enterTransition = { fadeIn(tween(FADE_MS)) },
        exitTransition = { fadeOut(tween(FADE_MS)) },
        builder = content,
    )
}
