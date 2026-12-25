package app.meshmap.feature.maps

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingState
import app.meshmap.atlas.MapQuestion
import app.meshmap.design.Glyph
import app.meshmap.design.IconButton
import app.meshmap.design.Label
import app.meshmap.design.ListRow
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.ProgressRow
import app.meshmap.design.SheetDialog
import app.meshmap.design.SheetHeader
import app.meshmap.design.Space
import app.meshmap.design.SwipeRow
import app.meshmap.design.SwipedRow
import app.meshmap.design.WideButton
import app.meshmap.design.formatSize
import app.meshmap.map.MapThumbnail

/** Карта, которой на телефоне ещё нет: скачать, продолжить или следить за ходом. */
@Composable
internal fun IncomingRow(map: IncomingMap, model: MapsViewModel, swiped: SwipedRow) {
    val cancel = { model.cancel(map) }
    when (val state = map.state) {
        is IncomingState.Loading -> ProgressRow(map.name, progressNote(state.progress, map.bytes), state.progress, cancel)
        IncomingState.Queued -> ProgressRow(map.name, "Ждёт очереди", 0f, cancel)
        IncomingState.NoLink -> ProgressRow(map.name, "Ждёт связи с сервером", 0f, cancel)
        IncomingState.Offered -> {
            val from = if (map.onServer) "Есть на сервере" else "Предлагает боец"
            DownloadRow(map, "$from, ${formatSize(map.bytes)}", "Скачать", model, swiped)
        }
        IncomingState.Failed -> DownloadRow(map, "Не докачалась. Продолжить", "Продолжить", model, swiped)
        IncomingState.NoSpace -> DownloadRow(map, "Не хватает места на телефоне. Продолжить", "Продолжить", model, swiped)
    }
}

/** Карту сервера из списка не убрать, а от предложенной бойцом можно отказаться. */
@Composable
private fun DownloadRow(map: IncomingMap, note: String, action: String, model: MapsViewModel, swiped: SwipedRow) {
    val download = { model.download(map) }
    val row = @Composable {
        ListRow(
            map.name, note = note, padding = PaddingValues(Space.s), onClick = download,
            leading = { MapThumbnail(path = null, Glyph.Map) },
            trailing = { IconButton(Glyph.Download, "$action ${map.name}", download, primary = true) },
        )
    }
    if (map.onServer) row() else SwipeRow(map.id, swiped, onDelete = { model.decline(map) }) { row() }
}

/** «2 из 4 МБ», а если единицы разные, «800 КБ из 4 МБ». */
internal fun progressNote(progress: Float, bytes: Long): String {
    val all = formatSize(bytes)
    val ready = formatSize((bytes * progress.toDouble()).toLong())
    return "${ready.removeSuffix(all.dropWhile { it != ' ' })} из $all"
}

/** Боец прислал карту. Окно встаёт поверх любого экрана. Если его закрыть без ответа, карта останется в «Моих картах». */
@Composable
public fun MapQuestionDialog(question: MapQuestion, onDownload: () -> Unit, onDecline: () -> Unit, onPostpone: () -> Unit) {
    SheetDialog(
        onPostpone,
        header = {
            val note = "${question.name}, ${formatSize(question.bytes)}"
            SheetHeader(question.title, onPostpone, Modifier.padding(bottom = Space.m), note) { MapThumbnail(path = null, Glyph.Map) }
        },
    ) {
        val text = if (question.fromServer) "Скачается с сервера отряда." else "По Bluetooth это может занять много времени. Пока карта качается, оставайтесь рядом."
        Label("$text Ход виден в «Моих картах».", color = MeshmapTheme.colors.textSecondary, maxLines = 6)
        WideButton("Скачать", onDownload, Modifier.padding(top = Space.l), Glyph.Download, primary = true)
        WideButton("Отклонить", onDecline, Modifier.padding(top = Space.s))
    }
}

/** То же говорит и уведомление. */
public val MapQuestion.title: String get() = "${author ?: "Боец"} присылает карту"
