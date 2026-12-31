package app.meshmap.server

import app.meshmap.journal.FileJournal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okio.IOException

/** Пока сервер на связи, отправляет ему новые строки журнала. */
public class JournalCourier(private val journal: FileJournal, private val server: WebSocketServerLink, scope: CoroutineScope) {
    init {
        scope.launch(Dispatchers.IO) {
            server.status.map { it?.phase == ServerStatus.Phase.Online }.distinctUntilChanged().collectLatest { online ->
                while (online) {
                    sendAll()
                    delay(EVERY_MS)
                }
            }
        }
    }

    private suspend fun sendAll() {
        try {
            for (piece in journal.unsent()) {
                server.sendJournal(piece.read())
                journal.markSent(piece)
            }
        } catch (_: IOException) {
            // Не вышло сейчас, уйдёт в следующий раз.
        }
    }

    private companion object {
        const val EVERY_MS = 60_000L
    }
}
