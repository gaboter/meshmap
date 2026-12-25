package app.meshmap.map

import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingState
import app.meshmap.design.formatSize

/** Как идёт загрузка: «2 из 4 МБ, 35 КБ/с». `null`, если карта сейчас не качается. */
public val IncomingMap.downloadNote: String?
    get() = when (val state = state) {
        is IncomingState.Loading -> listOfNotNull(readyOf(state.progress, bytes), state.speed?.let { "${formatSize(it)}/с" }).joinToString()
        IncomingState.Queued -> "Ждёт очереди"
        IncomingState.NoLink -> "Ждёт связи с сервером"
        IncomingState.Offered, IncomingState.Failed, IncomingState.NoSpace -> null
    }

/** От 0 до 1. */
public val IncomingMap.progress: Float get() = (state as? IncomingState.Loading)?.progress ?: 0f

/** О какой загрузке говорить, если строка одна: о той, что уже идёт. */
public fun List<IncomingMap>.mainDownload(): IncomingMap? =
    find { it.state is IncomingState.Loading } ?: find { it.downloadNote != null }

/** «2 из 4 МБ», а если единицы разные, «800 КБ из 4 МБ». */
private fun readyOf(progress: Float, bytes: Long): String {
    val all = formatSize(bytes)
    val ready = formatSize((bytes * progress.toDouble()).toLong())
    return "${ready.removeSuffix(all.dropWhile { it != ' ' })} из $all"
}
