package app.meshmap.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.engine.Event
import app.meshmap.engine.Pace
import app.meshmap.engine.Snapshot
import app.meshmap.engine.Vitals
import app.meshmap.preferences.UserPreferences
import app.meshmap.preferences.UserSettings
import app.meshmap.server.ServerStatus
import app.meshmap.session.GameSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

public class SettingsViewModel(
    private val session: GameSession,
    private val preferences: UserPreferences,
) : ViewModel() {

    public val snapshot: StateFlow<Snapshot?> = session.snapshot
    public val server: StateFlow<ServerStatus?> = session.server

    public val settings: StateFlow<UserSettings> =
        preferences.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserSettings())

    private val edited = MutableStateFlow(ButtonDraft())

    /** Кнопка состояния, которую сейчас правят. */
    public val button: StateFlow<ButtonDraft> get() = edited

    public fun save(settings: UserSettings) {
        viewModelScope.launch { preferences.save(settings) }
    }

    public fun setCallsign(callsign: String): Unit = send(Event.SetCallsign(callsign))

    /** Новый код получат все, кроме [remove]. */
    public fun changeCode(remove: Long? = null): Unit = send(Event.ChangeCode(remove))

    public fun setPace(pace: Pace): Unit = send(Event.SetPace(pace))

    /** Править кнопку [button]. `null`: новую. */
    public fun startButton(button: Vitals? = null) {
        edited.value = button?.let(::ButtonDraft) ?: ButtonDraft()
    }

    public fun changeButton(draft: ButtonDraft) {
        edited.value = draft
    }

    public fun saveButton(): Unit = send(edited.value.toCommand())

    public fun removeButton(button: Vitals): Unit = send(Event.RemoveButton(button.id))

    public fun restoreButton(button: Vitals): Unit = send(Event.RestoreButton(button.id))

    public fun leave(): Unit = send(Event.LeaveGame)

    public fun turnOff(): Unit = session.turnOff()

    private fun send(command: Event.Command) {
        viewModelScope.launch { session.request(command) }
    }
}
