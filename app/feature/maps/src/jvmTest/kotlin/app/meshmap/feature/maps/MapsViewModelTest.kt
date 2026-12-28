package app.meshmap.feature.maps

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.meshmap.atlas.Adding
import app.meshmap.atlas.AddingFailure
import app.meshmap.atlas.Draft
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingState
import app.meshmap.atlas.MapMove
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.MyMaps
import app.meshmap.atlas.OfflineMaps
import app.meshmap.atlas.OfflineRegion
import app.meshmap.atlas.PlaceSearch
import app.meshmap.atlas.RegionSize
import app.meshmap.atlas.SearchResult
import app.meshmap.atlas.Sharing
import app.meshmap.atlas.ViewedTiles
import app.meshmap.engine.CodeContent
import app.meshmap.engine.Event
import app.meshmap.engine.Place
import app.meshmap.engine.Refusal
import app.meshmap.engine.Snapshot
import app.meshmap.engine.Track
import app.meshmap.files.PickedFile
import app.meshmap.geo.Bounds
import app.meshmap.geo.Coverage
import app.meshmap.geo.Drawing
import app.meshmap.geo.Pin
import app.meshmap.geo.TileFile
import app.meshmap.geo.TileId
import app.meshmap.geo.TileSource
import app.meshmap.map.Follow
import app.meshmap.map.MapCamera
import app.meshmap.map.downloadNote
import app.meshmap.preferences.UserPreferences
import app.meshmap.server.ServerStatus
import app.meshmap.session.GameSession
import app.meshmap.session.GpsStatus
import app.meshmap.session.RadioStatus
import app.meshmap.session.SelfPlace
import app.meshmap.session.ServerRefusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class MapsViewModelTest {

    private val myMaps = FakeMaps()
    private val gameCamera = MapCamera()
    private val model =
        MapsViewModel(QuietSession, UserPreferences(MemoryStore()), myMaps, NoOffline, NoSearch, NoTiles, gameCamera)

    private val drawing = Drawing(pins = listOf(Pin(Place(-0.01, -0.01), "А"), Pin(Place(0.01, 0.01), "Б")))
    private val map = MyMap("a", "a.kmz", addedAt = 0, shown = false, drawing, thumbnail = null)

    @Test
    fun showing_on_the_map_only_moves_the_camera_even_if_i_am_inside() {
        assertEquals(Follow.Place, gameCamera.follow)
        model.showOnMap(map)
        assertEquals(emptyList(), myMaps.asked)
        assertEquals(Follow.Off, gameCamera.follow)
    }

    @Test
    fun moving_is_saved_only_when_asked() {
        assertTrue(model.startMoving(map))
        assertFalse(model.moved)
        model.placement = model.placement?.moved(1e-5, 0.0)?.turned(30.0)
        model.opacity = 0.4f
        assertTrue(model.moved)
        model.stopMoving()
        assertEquals(emptyList(), myMaps.asked)

        // Брошенная подгонка ничего не оставила следующей.
        model.startMoving(map)
        assertFalse(model.moved)
        assertEquals(1f, model.opacity)
    }

    @Test
    fun saved_place_is_where_the_next_moving_starts() {
        model.startMoving(map)
        val placed = assertNotNull(model.placement).moved(1e-5, 0.0).turned(30.0)
        model.placement = placed
        model.opacity = 0.4f
        model.saveMoving()
        val move = assertNotNull(myMaps.moved)
        assertEquals("opacity a 0.4", myMaps.asked.last())

        model.startMoving(map.copy(move = move, opacity = 0.4f))
        val again = assertNotNull(model.placement)
        assertEquals(placed.x, again.x, 1e-9)
        assertEquals(placed.turn, again.turn, 1e-6)
        assertEquals(0.4f, model.opacity)

        // Карту открыли и ничего не поменяли: место остаётся точь-в-точь прежним.
        model.saveMoving()
        assertEquals(move, myMaps.moved)

        model.moveBack()
        assertFalse(model.moved)
        model.saveMoving()
        assertEquals(null, myMaps.moved)
    }

    @Test
    fun ready_tiles_are_not_moved() {
        val tiles = Drawing(tiles = TileFile("a.mbtiles", 1, 2, Bounds(-1.0, -1.0, 1.0, 1.0)))
        assertFalse(model.startMoving(map.copy(drawing = tiles, original = tiles)))
        assertEquals(null, model.moving)
    }

    @Test
    fun progress_repeats_the_unit_only_when_it_differs() {
        assertEquals("2 из 4 МБ, 35 КБ/с", note(IncomingState.Loading(0.5f, 35L shl 10)))
        assertEquals("512 КБ из 4 МБ", note(IncomingState.Loading(0.125f)))
        assertEquals(null, note(IncomingState.Offered))
    }

    private fun note(state: IncomingState) = IncomingMap("a", "a.kmz", bytes = 4L shl 20, onServer = true, state).downloadNote

    @Test
    fun map_is_not_shared_while_bluetooth_is_off() = runBlocking {
        QuietSession.radio.value = RadioStatus.Off
        model.shareWithSquad(map)
        assertEquals(Sharing.NoBluetooth, model.sharing.first { it != null })
        QuietSession.radio.value = RadioStatus.Ready
    }

    @Test
    fun file_that_did_not_fit_is_added_again() = runBlocking {
        withTimeout(10_000) {
            val file = File("a.kmz")
            model.add(file)
            assertEquals(file, myMaps.files.receive())
            myMaps.adding.value = Adding.Failed("a.kmz", AddingFailure.NoSpace)
            model.retryAdding()
            assertEquals(file, myMaps.files.receive())

            // Эту карту прислал штаб.
            myMaps.adding.value = Adding.Failed("b.kmz", AddingFailure.NoSpace)
            model.retryAdding()
            assertEquals("cancel", myMaps.asked.last())
        }
    }
}

private class File(override val name: String) : PickedFile {
    override val size: Long? = null
    override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) = Unit
}

/** Помнит все просьбы. */
private class FakeMaps : MyMaps {
    val asked = mutableListOf<String>()
    val files = Channel<PickedFile>(Channel.UNLIMITED)
    var moved: MapMove? = null
    override val maps = MutableStateFlow(emptyList<MyMap>())
    override val adding = MutableStateFlow<Adding?>(null)
    override val draft = MutableStateFlow<Draft?>(null)
    override suspend fun add(file: PickedFile): MyMap? {
        files.send(file)
        return null
    }
    override fun cancelAdding() { asked += "cancel" }
    override suspend fun startDraft(file: PickedFile) = false
    override suspend fun saveDraft(name: String, corners: List<Place>): MyMap? = null
    override fun show(id: String, on: Boolean) { asked += "show $id $on" }
    override fun move(id: String, to: MapMove?) {
        asked += "move $id"
        moved = to
    }
    override fun setOpacity(id: String, opacity: Float) { asked += "opacity $id $opacity" }
    override fun delete(id: String) { asked += "delete $id" }
    override fun sourceOf(id: String): String? = null
}

private object NoOffline : OfflineMaps {
    override val regions = MutableStateFlow(emptyList<OfflineRegion>())
    override val viewed = MutableStateFlow(ViewedTiles(saving = false, 0))
    override fun sizeOf(bounds: Bounds) = RegionSize(0, tooBig = false)
    override fun download(name: String, bounds: Bounds) = Unit
    override fun refresh(id: Long) = Unit
    override fun cancel(id: Long) = Unit
    override fun delete(id: Long) = Unit
    override fun saveViewed(on: Boolean) = Unit
    override fun clearViewed() = Unit
}

private object NoSearch : PlaceSearch {
    override suspend fun find(query: String) = SearchResult.NoInternet
}

private object NoTiles : Coverage {
    override val changes = MutableStateFlow(0)
    override fun has(source: TileSource, tile: TileId) = false
}

private class MemoryStore : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}

/** Я стою в точке 0, 0, внутри карты из теста. */
private object QuietSession : GameSession {
    override val snapshot = MutableStateFlow<Snapshot?>(null)
    override val radio = MutableStateFlow(RadioStatus.Ready)
    override val gps = MutableStateFlow<GpsStatus>(GpsStatus.Off)
    override val self = MutableStateFlow<SelfPlace?>(SelfPlace(Place(0.0, 0.0), 5.0, course = null, live = true))
    override val heading = MutableStateFlow<Double?>(null)
    override val server = MutableStateFlow<ServerStatus?>(null)
    override suspend fun request(command: Event.Command): Refusal? = null
    override suspend fun track(id: Long): Track = Track(emptyList(), emptyList())
    override suspend fun picture(id: String): ByteArray? = null
    override suspend fun readCode(code: String): CodeContent? = null
    override suspend fun connectServer(link: String): ServerRefusal? = null
    override fun retryServer() = Unit
    override fun turnOff() = Unit
    override fun setCompassEnabled(enabled: Boolean) = Unit
    override fun refreshDevices() = Unit
}
