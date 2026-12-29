package app.meshmap.feature.game

import app.meshmap.markers.pictures
import app.meshmap.markers.title
import app.meshmap.markers.Choice
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.MyMaps
import app.meshmap.engine.Event
import app.meshmap.engine.Game
import app.meshmap.engine.Marker
import app.meshmap.engine.Place
import app.meshmap.engine.Vitals
import app.meshmap.files.loadPicture
import app.meshmap.geo.Coverage
import app.meshmap.map.MapCamera
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.MarkerKits
import app.meshmap.preferences.Spot
import app.meshmap.preferences.UserPreferences
import app.meshmap.preferences.UserSettings
import app.meshmap.server.ServerStatus
import app.meshmap.session.GameSession
import app.meshmap.session.GpsStatus
import app.meshmap.session.RadioStatus
import app.meshmap.session.SelfPlace
import kotlin.io.encoding.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

public data class GameState(
    val game: Game? = null,
    /** Мои кнопки состояния по порядку. */
    val buttons: List<Vitals> = emptyList(),
    val radio: RadioStatus = RadioStatus.Ready,
    val gps: GpsStatus = GpsStatus.Searching(0),
    val self: SelfPlace? = null,
    val settings: UserSettings = UserSettings(),
    /** Свои карты, которые сейчас показаны, нижние первыми. */
    val maps: List<MyMap> = emptyList(),
    /** Рисунки меток, которые стоят на карте. */
    val pictures: Map<String, ImageBitmap> = emptyMap(),
    val kit: MarkerKit = MarkerKit.Default,
    /** Рисунки своих меток из колеса. */
    val kitPictures: Map<String, ImageBitmap> = emptyMap(),
)

public class GameViewModel(
    private val session: GameSession,
    private val preferences: UserPreferences,
    private val kits: MarkerKits,
    maps: MyMaps,
    public val coverage: Coverage,
    public val camera: MapCamera,
    incoming: IncomingMaps = IncomingMaps.None,
) : ViewModel() {

    private val pictures = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())

    private val live = combine(
        session.snapshot, session.radio, session.gps, session.self, preferences.settings,
    ) { snapshot, radio, gps, self, settings ->
        GameState(snapshot?.game, snapshot?.buttons.orEmpty(), radio, gps, self, settings)
    }

    private val shownMaps = maps.maps.map { all -> all.filter { it.shown }.asReversed() }.distinctUntilChanged()

    public val state: StateFlow<GameState> = combine(
        live, shownMaps, pictures, kits.kit, kits.pictures(),
    ) { live, maps, pictures, kit, kitPictures ->
        live.copy(maps = maps, pictures = pictures, kit = kit, kitPictures = kitPictures)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GameState())

    /** Куда я смотрю. Нужно только самой карте, и меняется слишком часто, чтобы быть в [state]. */
    public val heading: StateFlow<Double?> = session.heading

    /** Меняется с каждым пакетом, поэтому в [state] его нет: иначе с ним пересобиралась бы вся карта. */
    public val server: StateFlow<ServerStatus?> = session.server

    /** Карты, которых на телефоне ещё нет, вместе с теми, что качаются. Тоже меняется часто. */
    public val incoming: StateFlow<List<IncomingMap>> = incoming.maps

    public fun retryServer(): Unit = session.retryServer()

    private val messageFlow = MutableStateFlow<String?>(null)

    /** Сообщение поверх карты. Ждёт, пока карту откроют. */
    public val message: StateFlow<String?> = messageFlow

    init {
        viewModelScope.launch {
            var before: Game? = null
            session.snapshot.map { it?.game }.collect { game ->
                serverNews(before, game)?.let { messageFlow.value = it }
                before = game
            }
        }
        viewModelScope.launch {
            session.snapshot.map { it?.game?.markers.orEmpty().mapNotNull(Marker::picture).toSet() }.distinctUntilChanged().collect(::loadPictures)
        }
    }

    /** Сказать что-то поверх карты. */
    public fun say(text: String) {
        messageFlow.value = text
    }

    public fun hideMessage() {
        messageFlow.value = null
    }

    public fun setWatched(watched: Boolean): Unit = session.setWatched(watched)

    public fun setVitals(vitals: Vitals): Unit = send(Event.SetVitals(vitals.id))

    public fun placeMarker(place: Place, choice: Choice) {
        val lifetime = state.value.settings.markerMinutes * 60L
        when (choice) {
            is Choice.Common -> send(Event.PlaceMarker(place.lat, place.lon, choice.kind, lifetime))
            is Choice.Own -> kits.picture(choice.id)?.let { picture ->
                send(Event.PlaceOwnMarker(place.lat, place.lon, choice.title, Base64.encode(picture), lifetime))
            }
        }
    }

    public fun removeMarker(marker: Marker): Unit = send(Event.RemoveMarker(marker.slot))

    public fun prolong(marker: Marker, minutes: Int): Unit =
        send(Event.ProlongMarker(marker.author, marker.slot, minutes * 60L))

    public fun watchTrail(player: Long, on: Boolean): Unit = send(Event.WatchTrail(player, on))

    public fun setMarkerMinutes(minutes: Int) {
        viewModelScope.launch { preferences.save(state.value.settings.copy(markerMinutes = minutes)) }
    }

    public fun savePlaces(landscape: Boolean, places: Map<String, Spot>) {
        val (settings, buttons) = state.value.run { settings to buttons }
        // Кнопки, которую удалили, на карте больше не будет.
        val current = places.filterKeys { key -> !MapControl.isState(key) || buttons.any { MapControl.State(it.id).key == key } }
        viewModelScope.launch { preferences.save(settings.copy(places = settings.places.with(landscape, current))) }
    }

    private suspend fun loadPictures(needed: Set<String>) {
        val missing = needed - pictures.value.keys
        val loaded = missing.mapNotNull { id -> session.picture(id)?.let { loadPicture(it, MarkerKits.PICTURE_SIDE) }?.let { id to it } }
        pictures.update { old -> old.filterKeys(needed::contains) + loaded }
    }

    private fun send(command: Event.Command) {
        viewModelScope.launch { session.request(command) }
    }
}
