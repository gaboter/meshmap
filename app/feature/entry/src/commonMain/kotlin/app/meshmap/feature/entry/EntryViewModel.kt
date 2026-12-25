package app.meshmap.feature.entry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.engine.CodeContent
import app.meshmap.engine.Event
import app.meshmap.engine.Refusal
import app.meshmap.engine.Snapshot
import app.meshmap.session.GameSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Почему по прочитанному коду не войти в отряд. */
public enum class CodeProblem {
    NotSquad,
    NewerVersion,
    GameEnded,

    /** Это компьютер, у которого отряда ещё нет. */
    LonelyComputer,
}

internal fun explain(refusal: Refusal, content: CodeContent?): CodeProblem = when {
    refusal == Refusal.NewerVersion -> CodeProblem.NewerVersion
    refusal == Refusal.GameEnded -> CodeProblem.GameEnded
    content?.server != null && content.squad == null -> CodeProblem.LonelyComputer
    else -> CodeProblem.NotSquad
}

/** Всё, что происходит до карты: позывной, вход в отряд, мои прежние отряды. */
public class EntryViewModel(private val session: GameSession) : ViewModel() {

    public val snapshot: StateFlow<Snapshot?> = session.snapshot

    private val lastProblem = MutableStateFlow<CodeProblem?>(null)

    /** Почему последний код не подошёл. */
    public val problem: StateFlow<CodeProblem?> get() = lastProblem

    private var lastCode: String? = null

    public fun setCallsign(callsign: String): Unit = send(Event.SetCallsign(callsign))

    public fun createSquad(name: String): Unit = send(Event.CreateSquad(name.trim(), GAME_SECS))

    public fun openSolo(): Unit = send(Event.OpenSolo)

    public fun resume(game: Long): Unit = send(Event.ResumeGame(game))

    public fun delete(game: Long): Unit = send(Event.DeleteGame(game))

    /** Камера отдаёт один и тот же код много раз подряд, пробуем его однажды. */
    public fun join(code: String) {
        if (code == lastCode) return
        lastCode = code
        viewModelScope.launch {
            lastProblem.value = session.request(Event.JoinSquad(code))?.let { refusal -> explain(refusal, session.readCode(code)) }
        }
    }

    private fun send(command: Event.Command) {
        viewModelScope.launch { session.request(command) }
    }

    private companion object {
        /** Отряд собирают на два-три дня, берём запас. */
        const val GAME_SECS = 7L * 24 * 60 * 60
    }
}
