package app.meshmap.shell

import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.MapQuestion
import app.meshmap.design.formatSize
import app.meshmap.feature.maps.title
import app.meshmap.session.Note
import app.meshmap.session.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Вопрос о карте от бойца уведомлением, когда приложения нет на экране. Без разрешения игрок увидит вопрос, когда вернётся. */
public class MapNotification(incoming: IncomingMaps, scope: CoroutineScope) {
    init {
        scope.launch { Notifications.follow("map", incoming.question.map { it?.toNote() }) }
    }

    private fun MapQuestion.toNote() = Note(title, "$name, ${formatSize(bytes)}", loud = true)
}
