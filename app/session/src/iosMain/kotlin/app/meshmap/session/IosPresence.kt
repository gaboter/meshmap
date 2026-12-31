package app.meshmap.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import platform.posix._exit
import platform.posix.usleep

/**
 * Уведомление игры, пока приложения нет на экране. Жить с погашенным экраном приложению даёт GPS,
 * а не оно, поэтому без разрешения на уведомления игра всё равно идёт.
 */
public class IosPresence(scope: CoroutineScope) : Presence {
    private val notice = MutableStateFlow<Notice?>(null)
    private val pressed = Channel<Int>(Channel.UNLIMITED)
    private val quit = Channel<Unit>(Channel.CONFLATED)

    override val vitals: Flow<Int> = pressed.receiveAsFlow()

    override val quits: Flow<Unit> = quit.receiveAsFlow()

    init {
        scope.launch { Notifications.follow(ID, notice.map { it?.toNote() }) }
        scope.launch { Notifications.presses.collect(::onPressed) }
    }

    override fun show(notice: Notice?) {
        this.notice.value = notice
    }

    override fun refresh(): Unit = Unit

    override fun turnOff() {
        notice.value = null
        Notifications.clear()
        // Уведомления убирает другой процесс. За это же время успевают выключиться Bluetooth и GPS.
        usleep(FAREWELL_US)
        // Обычный exit разбирал бы память, пока другие потоки ещё рисуют, и приложение могло бы упасть.
        _exit(0)
    }

    private fun onPressed(button: String) {
        if (button == QUIT) quit.trySend(Unit) else button.toIntOrNull()?.let(pressed::trySend)
    }

    /** iPhone сам показывает начало текста, а целиком его видно, если уведомление развернуть. */
    private fun Notice.toNote() = Note(title.ifBlank { "Связь с отрядом" }, details, buttons.map { "${it.id}" to it.title } + (QUIT to "Закрыть"))

    private companion object {
        const val ID = "game"
        const val QUIT = "quit"
        const val FAREWELL_US = 700_000u
    }
}
