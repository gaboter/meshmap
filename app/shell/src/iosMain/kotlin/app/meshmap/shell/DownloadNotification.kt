package app.meshmap.shell

import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.IncomingState
import app.meshmap.map.downloadNote
import app.meshmap.map.mainDownload
import app.meshmap.map.progress
import app.meshmap.session.Note
import app.meshmap.session.Notifications
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Ход загрузки карты, пока приложения нет на экране. Если карта не докачалась, уведомление остаётся и говорит об этом. */
public class DownloadNotification(incoming: IncomingMaps, scope: CoroutineScope) {
    /** О какой карте уведомление говорит сейчас. */
    private var shown: String? = null
    private var note: Note? = null

    init {
        scope.launch {
            Notifications.follow("download", combine(incoming.maps, Notifications.onScreen) { maps, onScreen -> next(maps, onScreen) })
        }
    }

    private fun next(maps: List<IncomingMap>, onScreen: Boolean): Note? {
        val current = maps.mainDownload()
        val before = shown
        shown = current?.id
        when {
            current != null -> note = current.running()
            // Чем кончилась загрузка, игрок увидел в самом приложении.
            onScreen -> note = null
            before != null -> note = maps.find { it.id == before }?.stopped()
        }
        return note
    }

    /** Полоску iPhone в уведомлении не рисует, поэтому проценты. */
    private fun IncomingMap.running(): Note {
        val percent = if (state is IncomingState.Loading) "${(progress * 100).roundToInt()}%, " else ""
        return Note(name, percent + downloadNote)
    }

    private fun IncomingMap.stopped(): Note? = when (state) {
        IncomingState.NoSpace -> Note(name, "Нет места на телефоне")
        IncomingState.Failed -> Note(name, "Не докачалась")
        else -> null
    }
}
