package app.meshmap.feature.tracks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.atlas.LayerChoice
import app.meshmap.atlas.MyMaps
import app.meshmap.engine.Event
import app.meshmap.engine.Snapshot
import app.meshmap.engine.TrackPoint
import app.meshmap.geo.Coverage
import app.meshmap.preferences.UserPreferences
import app.meshmap.session.GameSession
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

public class TracksViewModel(
    private val session: GameSession,
    preferences: UserPreferences,
    public val coverage: Coverage,
    myMaps: MyMaps,
) : ViewModel() {

    public val snapshot: StateFlow<Snapshot?> = session.snapshot

    /** Слои просмотра. Настройки игры отсюда только читаются. */
    public val layerChoice: LayerChoice = LayerChoice(preferences.settings.map { it.background }, myMaps.maps, viewModelScope)

    public suspend fun points(id: Long): List<TrackPoint> = session.track(id)

    /** Запись, которой не хватило места, для ядра всё ещё включена. Чтобы начать заново, её сначала выключаем. */
    public fun record(on: Boolean) {
        val stuck = on && snapshot.value?.recording?.failed == true
        if (stuck) send(Event.RecordTrack(false), Event.RecordTrack(true)) else send(Event.RecordTrack(on))
    }

    public fun watchMyTrail(on: Boolean): Unit = send(Event.WatchMyTrail(on))

    public fun watchTrails(on: Boolean): Unit = send(Event.WatchTrails(on))

    /**
     * Удаляет готовую запись. Трек, который пишется сейчас, в снимок не входит, и трогать его нельзя:
     * ядро продолжило бы писать в удалённую запись.
     */
    public fun delete(id: Long) {
        if (snapshot.value?.tracks.orEmpty().any { it.id == id }) send(Event.DeleteTrack(id))
    }

    private fun send(vararg commands: Event.Command) {
        viewModelScope.launch { commands.forEach { session.request(it) } }
    }
}
