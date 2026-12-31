package app.meshmap.shell

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMaps
import app.meshmap.feature.maps.MapQuestionDialog

/** Боец прислал карту: спрашиваем поверх любого экрана. */
@Composable
public fun AskAboutMap(incoming: IncomingMaps) {
    val question = incoming.question.collectAsStateWithLifecycle().value ?: return
    MapQuestionDialog(
        question = question,
        onDownload = { incoming.download(question.id) },
        onDecline = { incoming.decline(question.id) },
        onPostpone = { incoming.postpone(question.id) },
    )
}
