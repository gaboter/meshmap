package app.meshmap.feature.server

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.meshmap.engine.Event
import app.meshmap.server.ServerStatus
import app.meshmap.session.GameSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Сервер отряда и всё, что приходит кодом или ссылкой. */
public class ServerViewModel(private val session: GameSession) : ViewModel() {

    public val status: StateFlow<ServerStatus?> = session.server

    private val requestFlow = MutableStateFlow<LinkRequest?>(null)

    /** Вопрос игроку, подключение или ошибка. `null`: ничего не происходит. */
    public val request: StateFlow<LinkRequest?> = requestFlow

    private val scanProblemFlow = MutableStateFlow<LinkProblem?>(null)

    /** Почему не подошёл код, на который навели камеру. */
    public val scanProblem: StateFlow<LinkProblem?> = scanProblemFlow

    /** Код из ссылки, которую открыли в другом приложении. Только спрашивает, что с ним делать. */
    public fun read(text: String) {
        if (requestFlow.value is LinkRequest.Connecting) return
        viewModelScope.launch { requestFlow.value = requestFor(linkIn(text)) }
    }

    /** Ссылку вставили и нажали «Подключиться»: ещё раз спрашиваем, только если заменим другой сервер. */
    public fun connect(text: String) {
        if (requestFlow.value is LinkRequest.Connecting) return
        viewModelScope.launch {
            val request = requestFor(linkIn(text))
            if (request is LinkRequest.Connect && request.instead == null) connect(request) else requestFlow.value = request
        }
    }

    public fun startScan() {
        scanProblemFlow.value = null
        requestFlow.value = null
    }

    /** Код с камеры. Неподходящий объясняем прямо под картинкой, камеру не закрываем. */
    public fun scan(code: String) {
        if (requestFlow.value != null) return
        viewModelScope.launch {
            val request = requestFor(code)
            if (request is LinkRequest.Failed) scanProblemFlow.value = request.problem else requestFlow.value = request
        }
    }

    private suspend fun requestFor(code: String): LinkRequest =
        requestFor(code, session.readCode(code), session.snapshot.filterNotNull().first().game)

    /** Игрок согласился. */
    public fun confirm() {
        when (val asked = requestFlow.value) {
            is LinkRequest.Join -> {
                requestFlow.value = null
                send(Event.JoinSquad(asked.code))
            }
            is LinkRequest.Connect -> connect(asked)
            is LinkRequest.Connecting, is LinkRequest.Failed, null -> Unit
        }
    }

    public fun dismiss() {
        requestFlow.value = null
    }

    public fun share(on: Boolean): Unit = send(Event.ShareServer(on))

    public fun retry(): Unit = session.retryServer()

    public fun disconnect(): Unit = send(Event.DisconnectServer)

    private fun connect(asked: LinkRequest.Connect) {
        requestFlow.value = LinkRequest.Connecting(asked.server)
        viewModelScope.launch {
            requestFlow.value = session.connectServer(asked.code)?.let { LinkRequest.Failed(problemOf(it), asked.code) }
        }
    }

    private fun send(command: Event.Command) {
        viewModelScope.launch { session.request(command) }
    }
}
