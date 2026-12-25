package app.meshmap.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.engine.Event
import app.meshmap.engine.Snapshot
import app.meshmap.preferences.UserPreferences
import app.meshmap.preferences.UserSettings
import app.meshmap.session.GameSession
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

public class SettingsViewModel(
    private val session: GameSession,
    private val preferences: UserPreferences,
) : ViewModel() {

    public val snapshot: StateFlow<Snapshot?> = session.snapshot

    public val settings: StateFlow<UserSettings> =
        preferences.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())

    public fun save(settings: UserSettings) {
        viewModelScope.launch { preferences.save(settings) }
    }

    public fun setCallsign(callsign: String): Unit = send(Event.SetCallsign(callsign))

    /** Новый код получат все, кроме [remove]. */
    public fun changeCode(remove: Long? = null): Unit = send(Event.ChangeCode(remove))

    public fun leave(): Unit = send(Event.LeaveGame)

    public fun turnOff(): Unit = session.turnOff()

    private fun send(command: Event.Command) {
        viewModelScope.launch { session.request(command) }
    }
}
