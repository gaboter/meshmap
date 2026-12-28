package app.meshmap.feature.maps

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.atlas.Adding
import app.meshmap.atlas.Draft
import app.meshmap.atlas.FoundPlace
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.LayerChoice
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.MyMaps
import app.meshmap.atlas.OfflineMaps
import app.meshmap.atlas.OfflineRegion
import app.meshmap.atlas.PlaceSearch
import app.meshmap.atlas.RegionSize
import app.meshmap.atlas.SearchResult
import app.meshmap.atlas.Sharing
import app.meshmap.atlas.ViewedTiles
import app.meshmap.engine.Snapshot
import app.meshmap.files.PickedFile
import app.meshmap.geo.Bounds
import app.meshmap.geo.Coverage
import app.meshmap.geo.TileSource
import app.meshmap.geo.Viewport
import app.meshmap.map.MapCamera
import app.meshmap.preferences.UserPreferences
import app.meshmap.preferences.UserSettings
import app.meshmap.session.GameSession
import app.meshmap.session.RadioStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Что сейчас с поиском места. */
public sealed interface Search {
    public data object Idle : Search
    public data object Busy : Search
    public data class Done(val result: SearchResult) : Search
}

/** Своя карта, которую подгоняют, и рамка вокруг неё: на месте из файла и там, где она была вначале. */
internal class Moving(val map: MyMap, val home: Placement, val start: Placement)

public class MapsViewModel(
    private val session: GameSession,
    private val preferences: UserPreferences,
    private val myMaps: MyMaps,
    private val offlineMaps: OfflineMaps,
    private val places: PlaceSearch,
    public val coverage: Coverage,
    private val gameCamera: MapCamera,
    private val incomingMaps: IncomingMaps = IncomingMaps.None,
) : ViewModel() {

    public val maps: StateFlow<List<MyMap>> = myMaps.maps
    public val adding: StateFlow<Adding?> = myMaps.adding
    public val draft: StateFlow<Draft?> = myMaps.draft

    /** Карты, которых на телефоне ещё нет: с сервера и от бойцов. */
    public val incoming: StateFlow<List<IncomingMap>> = incomingMaps.maps
    public val regions: StateFlow<List<OfflineRegion>> = offlineMaps.regions
    public val viewed: StateFlow<ViewedTiles> = offlineMaps.viewed
    public val search: StateFlow<Search> get() = searching

    public val settings: StateFlow<UserSettings> =
        preferences.settings.stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    /** Что видно на карте, пока ставят картинку или подгоняют свою карту. */
    public val layerChoice: LayerChoice = LayerChoice(preferences.settings.map { it.background }, myMaps.maps, viewModelScope)

    /** Открыт отряд, а не одна карта: есть с кем делиться. */
    public val inSquad: StateFlow<Boolean> =
        session.snapshot.map { it.inSquad }.stateIn(viewModelScope, SharingStarted.Eagerly, session.snapshot.value.inSquad)

    public val radio: StateFlow<RadioStatus> = session.radio

    private val sharingFlow = MutableStateFlow<Sharing?>(null)

    /** Чем кончилось «Поделиться с отрядом». `null`: сказать нечего. */
    public val sharing: StateFlow<Sharing?> = sharingFlow

    private val searching = MutableStateFlow<Search>(Search.Idle)
    private var searchJob: Job? = null

    /** Файл, который добавляли последним: если не хватило места, его пробуют ещё раз. */
    private var lastFile: PickedFile? = null

    /** Где лежит картинка, которую ставят на карту. `null`, пока её не положили. */
    internal var placement: Placement? by mutableStateOf(null)

    /** `null`, если ставят новую картинку. */
    internal var moving: Moving? by mutableStateOf(null)
        private set

    /** Подгоняемая карта лежит не там, где записано в файле. */
    internal val moved: Boolean get() = moving?.let { placement != it.home } ?: false

    /** Видимость того, что ставят или подгоняют, от 0 до 1. Сохраняется вместе с местом. */
    internal var opacity: Float by mutableFloatStateOf(1f)

    /** Выбранную картинку открыть не удалось. */
    internal var draftFailed: Boolean by mutableStateOf(false)

    /** Место, вокруг которого выбирают офлайн-карту. */
    internal var regionTarget: FoundPlace? = null

    /** Карта в настройках начинает с того места, где игрок остановился в игре. */
    internal val startView: Viewport? get() = gameCamera.view

    public fun setBackground(background: TileSource?) {
        viewModelScope.launch { preferences.save(settings.value.copy(background = background)) }
    }

    // --- Свои карты

    public fun add(file: PickedFile) {
        lastFile = file
        viewModelScope.launch { myMaps.add(file)?.let(::lookAt) }
    }

    public fun cancelAdding(): Unit = myMaps.cancelAdding()

    /** Карту мог добавлять и не игрок, а штаб: её файла у нас уже нет. */
    internal fun retryAdding() {
        val file = lastFile?.takeIf { it.name == adding.value?.name }
        if (file != null) add(file) else cancelAdding()
    }

    public fun startDraft(file: PickedFile, onReady: () -> Unit) {
        viewModelScope.launch {
            stopMoving()
            layerChoice.reset()
            opacity = DRAFT_OPACITY
            if (myMaps.startDraft(file)) onReady() else draftFailed = true
        }
    }

    public fun saveDraft(name: String) {
        val corners = placement?.corners ?: return
        val opacity = opacity
        viewModelScope.launch {
            myMaps.saveDraft(name.trim(), corners)?.let { map ->
                if (opacity != map.opacity) myMaps.setOpacity(map.id, opacity)
                lookAt(map)
            }
            // Пока картинка сохранялась, могли взяться за другую карту.
            if (moving == null) stopMoving()
        }
    }

    /** Начинает подгонку уже добавленной карты. `false`, если её нельзя двигать. */
    public fun startMoving(map: MyMap): Boolean {
        val home = frameOf(map.original)?.takeIf { map.canMove } ?: return false
        val start = map.move?.let(home::movedBy) ?: home
        moving = Moving(map, home, start)
        placement = start
        opacity = map.opacity
        layerChoice.reset()
        return true
    }

    /** Ставит подгоняемую карту как в файле. Запомнится после [saveMoving]. */
    public fun moveBack() {
        placement = moving?.home ?: return
    }

    public fun saveMoving() {
        val moving = moving ?: return
        val map = moving.map
        // Рамка хранит место не точь-в-точь, а карта, которую не трогали, должна и дальше следовать за сервером.
        val move = if (placement == moving.start) map.move else placement?.moveFrom(moving.home)
        myMaps.move(map.id, move)
        myMaps.setOpacity(map.id, opacity)
        lookAt(map.copy(drawing = move?.applyTo(map.original) ?: map.original))
    }

    /** Подгонка закончена. Что не сохранили, пропадает. */
    public fun stopMoving() {
        moving = null
        placement = null
        opacity = 1f
    }

    /** Ведёт к этой карте камеру игры, где бы ни был я сам. Скрытую не включает: для этого есть глаз. */
    public fun showOnMap(map: MyMap) {
        map.drawing.bounds?.let(gameCamera::fit)
    }

    public fun show(map: MyMap, on: Boolean) {
        myMaps.show(map.id, on)
        if (on) lookAt(map)
    }

    public fun delete(map: MyMap): Unit = myMaps.delete(map.id)

    public fun share(map: MyMap, onReady: (path: String) -> Unit) {
        viewModelScope.launch { withContext(Dispatchers.Default) { myMaps.sourceOf(map.id) }?.let(onReady) }
    }

    public fun shareWithSquad(map: MyMap) {
        viewModelScope.launch {
            // Без Bluetooth рядом тоже никого, но дело не в этом.
            sharingFlow.value = if (radio.value == RadioStatus.Ready) incomingMaps.share(map) else Sharing.NoBluetooth
        }
    }

    public fun forgetSharing() {
        sharingFlow.value = null
    }

    // --- Карты с сервера и от бойцов

    public fun download(map: IncomingMap): Unit = incomingMaps.download(map.id)

    public fun cancel(map: IncomingMap): Unit = incomingMaps.cancel(map.id)

    public fun decline(map: IncomingMap): Unit = incomingMaps.decline(map.id)

    /** Если я не на этой карте, игра покажет её сама. Иначе камера остаётся со мной. */
    private fun lookAt(map: MyMap) {
        val bounds = map.drawing.bounds ?: return
        val me = session.self.value?.place
        if (me == null || me !in bounds) gameCamera.fit(bounds)
    }

    // --- Офлайн-карты

    public fun sizeOf(bounds: Bounds): RegionSize = offlineMaps.sizeOf(bounds)

    /** Участок без названия получает номер, чтобы отличаться от других таких же. */
    public fun download(name: String?, bounds: Bounds) {
        val taken = regions.value.map { it.name }
        offlineMaps.download(name ?: generateSequence(1) { it + 1 }.map { "Участок $it" }.first { it !in taken }, bounds)
    }

    public fun refresh(region: OfflineRegion): Unit = offlineMaps.refresh(region.id)

    public fun cancel(region: OfflineRegion): Unit = offlineMaps.cancel(region.id)

    public fun delete(region: OfflineRegion): Unit = offlineMaps.delete(region.id)

    public fun saveViewed(on: Boolean): Unit = offlineMaps.saveViewed(on)

    public fun clearViewed(): Unit = offlineMaps.clearViewed()

    // --- Поиск

    public fun find(query: String) {
        if (query.isBlank()) return
        searchJob?.cancel()
        searching.value = Search.Busy
        searchJob = viewModelScope.launch { searching.value = Search.Done(places.find(query)) }
    }

    public fun forgetSearch() {
        searchJob?.cancel()
        searching.value = Search.Idle
    }

    private companion object {
        /** Сквозь новую картинку сразу видно карту, иначе её не совместить. */
        const val DRAFT_OPACITY = 0.7f
    }
}

private val Snapshot?.inSquad: Boolean get() = this?.game?.solo == false
