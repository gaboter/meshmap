package app.meshmap.feature.tracks

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.meshmap.atlas.Adding
import app.meshmap.atlas.Draft
import app.meshmap.atlas.MapMove
import app.meshmap.atlas.MyMap
import app.meshmap.atlas.MyMaps
import app.meshmap.engine.CodeContent
import app.meshmap.engine.Event
import app.meshmap.engine.Place
import app.meshmap.engine.Recording
import app.meshmap.engine.Refusal
import app.meshmap.engine.Snapshot
import app.meshmap.engine.Track
import app.meshmap.engine.TrackCard
import app.meshmap.files.PickedFile
import app.meshmap.geo.Coverage
import app.meshmap.geo.Drawing
import app.meshmap.geo.TileId
import app.meshmap.geo.TileSource
import app.meshmap.preferences.UserPreferences
import app.meshmap.preferences.UserSettings
import app.meshmap.session.GameSession
import app.meshmap.session.GpsStatus
import app.meshmap.server.ServerStatus
import app.meshmap.session.RadioStatus
import app.meshmap.session.SelfPlace
import app.meshmap.session.ServerRefusal
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class TracksViewModelTest {

    private val session = FakeSession(Snapshot("Ворон", tracks = listOf(TrackCard(1, null, 0, 10, 5.0), TrackCard(2, null, 20, 30, 5.0))))
    private val store = MemoryStore()
    private val preferences = UserPreferences(store)
    private val myMaps = FakeMaps()
    private val model = TracksViewModel(session, preferences, NoTiles, myMaps)

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(10_000) { body() } }

    @Test
    fun viewer_starts_as_in_the_game_and_does_not_change_it() = test {
        preferences.save(UserSettings(background = TileSource.Satellite))
        val choice = model.layerChoice
        val start = choice.layers.first { it.background == TileSource.Satellite && it.maps == myMaps.maps.value }
        val saved = store.data.value

        choice.setBackground(null)
        start.maps.forEach { choice.show(it, !it.shown) }
        choice.layers.first { layers -> layers.background == null && layers.maps.map { it.shown } == listOf(false, true) }

        assertEquals(saved, store.data.value)
        assertEquals(emptyList(), myMaps.touched)
    }

    @Test
    fun stuck_recording_is_started_anew() = test {
        session.snapshot.value = Snapshot("Ворон", recording = Recording(on = true, failed = true))
        model.record(true)
        assertEquals(listOf(false, true).map(Event::RecordTrack), List(2) { session.requests.receive() })
    }

    @Test
    fun finished_track_is_deleted_once_and_the_rest_stay() = test {
        model.delete(1)
        assertEquals(Event.DeleteTrack(1), session.requests.receive())
        assertEquals(listOf(2L), model.snapshot.first { it?.tracks?.size == 1 }?.tracks?.map { it.id })
        // Второй смах по той же строке.
        model.delete(1)
        model.delete(2)
        assertEquals(Event.DeleteTrack(2), session.requests.receive())
    }

    /** Ядро не показывает в снимке трек, который сейчас пишется. */
    @Test
    fun track_being_recorded_is_not_deleted() = test {
        model.delete(3)
        model.record(false)
        assertEquals(Event.RecordTrack(false), session.requests.receive())
    }

    /** Без своих карт просмотр работал бы молча, поэтому проверяем, что приложение их передаёт. */
    @Test
    fun application_gives_my_maps_to_the_viewer() = test {
        val koin = koinApplication {
            modules(
                module {
                    single<GameSession> { session }
                    single { preferences }
                    single<Coverage> { NoTiles }
                    single<MyMaps> { myMaps }
                    viewModelOf(::TracksViewModel)
                },
            )
        }.koin
        koin.get<TracksViewModel>().layerChoice.layers.first { it.maps.size == 2 }
    }
}

private fun myMap(id: String, shown: Boolean) = MyMap(id, "$id.kmz", addedAt = 0, shown, Drawing(), thumbnail = null)

private object NoTiles : Coverage {
    override val changes = MutableStateFlow(0)
    override fun has(source: TileSource, tile: TileId) = false
}

private class MemoryStore : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}

/** Удаляет записи, как ядро, и помнит все просьбы. */
private class FakeSession(start: Snapshot) : GameSession {
    val requests = Channel<Event.Command>(Channel.UNLIMITED)
    override val snapshot = MutableStateFlow<Snapshot?>(start)
    override val radio = MutableStateFlow(RadioStatus.Ready)
    override val gps = MutableStateFlow<GpsStatus>(GpsStatus.Off)
    override val self = MutableStateFlow<SelfPlace?>(null)
    override val heading = MutableStateFlow<Double?>(null)
    override val server = MutableStateFlow<ServerStatus?>(null)
    override suspend fun request(command: Event.Command): Refusal? {
        if (command is Event.DeleteTrack) {
            snapshot.value = snapshot.value?.let { old -> old.copy(tracks = old.tracks.filter { it.id != command.track }) }
        }
        requests.send(command)
        return null
    }
    override suspend fun track(id: Long): Track = Track(emptyList(), emptyList())
    override suspend fun picture(id: String): ByteArray? = null
    override suspend fun readCode(code: String): CodeContent? = null
    override suspend fun connectServer(link: String): ServerRefusal? = null
    override fun retryServer() = Unit
    override fun turnOff() = Unit
    override fun setCompassEnabled(enabled: Boolean) = Unit
    override fun refreshDevices() = Unit
}

private class FakeMaps : MyMaps {
    /** Карты, видимость которых поменяли в игре. */
    val touched = mutableListOf<String>()
    override val maps = MutableStateFlow(listOf(myMap("b", shown = true), myMap("a", shown = false)))
    override val adding = MutableStateFlow<Adding?>(null)
    override val draft = MutableStateFlow<Draft?>(null)
    override suspend fun add(file: PickedFile): MyMap? = null
    override fun cancelAdding() = Unit
    override suspend fun startDraft(file: PickedFile) = false
    override suspend fun saveDraft(name: String, corners: List<Place>): MyMap? = null
    override fun show(id: String, on: Boolean) { touched += id }
    override fun move(id: String, to: MapMove?) { touched += id }
    override fun setOpacity(id: String, opacity: Float) { touched += id }
    override fun delete(id: String) { touched += id }
    override fun sourceOf(id: String): String? = null
}
