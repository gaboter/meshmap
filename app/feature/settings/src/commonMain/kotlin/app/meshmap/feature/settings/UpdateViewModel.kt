package app.meshmap.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.update.Checked
import app.meshmap.update.Downloaded
import app.meshmap.update.Release
import app.meshmap.update.Updates
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Где мы на пути к новой версии. */
public sealed interface UpdateState {
    public data object Idle : UpdateState
    public data object Checking : UpdateState
    public data object Latest : UpdateState
    public data object NoAnswer : UpdateState
    public data class Found(val release: Release) : UpdateState
    public data class Downloading(val release: Release, val progress: Float) : UpdateState

    /** [broken]: скачалось, но не прошло проверку. */
    public data class Failed(val release: Release, val broken: Boolean) : UpdateState

    /** Пора открыть системную установку. */
    public data class Ready(val path: String) : UpdateState

    /** Игрок не разрешил meshmap ставить приложения. */
    public data object NotAllowed : UpdateState
}

/** Проверка обновления. Начинается, только когда игрок открыл справку: пока она открыта, состояние не [UpdateState.Idle]. */
public class UpdateViewModel(private val updates: Updates) : ViewModel() {

    private val stateFlow = MutableStateFlow<UpdateState>(UpdateState.Idle)
    public val state: StateFlow<UpdateState> = stateFlow
    private var work: Job? = null

    public val installed: String get() = updates.installed

    public fun check() {
        if (stateFlow.value != UpdateState.Idle && stateFlow.value != UpdateState.NoAnswer) return
        start(UpdateState.Checking) {
            when (val checked = updates.check()) {
                is Checked.Found -> UpdateState.Found(checked.release)
                Checked.Latest -> UpdateState.Latest
                Checked.NoAnswer -> UpdateState.NoAnswer
            }
        }
    }

    public fun download(release: Release): Unit = start(UpdateState.Downloading(release, 0f)) {
        val downloaded = updates.download(release) { progress ->
            // После отмены запоздавший кусок не должен вернуть окно на экран.
            stateFlow.update { if (it is UpdateState.Downloading) it.copy(progress = progress) else it }
        }
        when (downloaded) {
            is Downloaded.Ready -> UpdateState.Ready(downloaded.path)
            Downloaded.Failed -> UpdateState.Failed(release, broken = false)
            Downloaded.Broken -> UpdateState.Failed(release, broken = true)
        }
    }

    /**
     * Игрок вернулся из настроек, где разрешают установку, или просит открыть их ещё раз.
     * Android мог за это время перезапустить приложение, поэтому скачанный файл ищем заново.
     */
    public fun continueInstall(allowed: Boolean = true) {
        if (!allowed) {
            stateFlow.value = UpdateState.NotAllowed
            return
        }
        start(UpdateState.Idle) { updates.ready()?.let(UpdateState::Ready) ?: UpdateState.Idle }
    }

    /** Прерывает скачивание, но окно оставляет: начать заново можно сразу. */
    public fun cancelDownload() {
        val downloading = stateFlow.value as? UpdateState.Downloading ?: return
        work?.cancel()
        stateFlow.value = UpdateState.Found(downloading.release)
    }

    /** Закрывает окно и прерывает то, что идёт. */
    public fun dismiss() {
        work?.cancel()
        stateFlow.value = UpdateState.Idle
    }

    private fun start(first: UpdateState, block: suspend () -> UpdateState) {
        work?.cancel()
        stateFlow.value = first
        work = viewModelScope.launch { stateFlow.value = block() }
    }
}
