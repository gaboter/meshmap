package app.meshmap.map

import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingState
import app.meshmap.design.formatProgress
import app.meshmap.design.formatSize

/** Как идёт загрузка: «2 из 4 МБ, 35 КБ/с». `null`, если карта сейчас не качается. */
public val IncomingMap.downloadNote: String?
    get() = when (val state = state) {
        is IncomingState.Loading -> listOfNotNull(formatProgress((bytes * state.progress.toDouble()).toLong(), bytes), state.speed?.let { "${formatSize(it)}/с" }).joinToString()
        IncomingState.Queued -> "Ждёт очереди"
        IncomingState.NoLink -> "Ждёт связи с сервером"
        IncomingState.Offered, IncomingState.Failed, IncomingState.NoSpace -> null
    }

/** От 0 до 1. */
public val IncomingMap.progress: Float get() = (state as? IncomingState.Loading)?.progress ?: 0f

/** О какой загрузке говорить, если строка одна: о той, что уже идёт. */
public fun List<IncomingMap>.mainDownload(): IncomingMap? =
    find { it.state is IncomingState.Loading } ?: find { it.downloadNote != null }
