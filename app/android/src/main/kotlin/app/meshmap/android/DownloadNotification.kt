package app.meshmap.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import app.meshmap.atlas.IncomingMap
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.IncomingState
import app.meshmap.map.downloadNote
import app.meshmap.map.mainDownload
import app.meshmap.map.progress
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Ход загрузки карты в шторке телефона. Если карта не докачалась, уведомление остаётся и говорит об этом. */
class DownloadNotification(private val context: Context, incoming: IncomingMaps, scope: CoroutineScope) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** О какой карте уведомление говорит сейчас. */
    private var shown: String? = null

    init {
        scope.launch {
            incoming.maps.collect { maps ->
                update(maps)
                // Чаще Android всё равно не покажет.
                delay(PAUSE_MS)
            }
        }
    }

    private fun update(maps: List<IncomingMap>) {
        val current = maps.mainDownload()
        val before = shown
        shown = current?.id
        when {
            current != null -> show(running(current))
            before != null -> maps.find { it.id == before && it.state.isStopped }?.let { show(stopped(it)) } ?: manager.cancel(ID)
        }
    }

    private fun show(notification: Notification) {
        if (!manager.areNotificationsEnabled()) return
        val name = context.getString(R.string.downloads_channel)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW))
        manager.notify(ID, notification)
    }

    private fun running(map: IncomingMap) = builder(map)
        .setContentText(map.downloadNote)
        .setProgress(100, (map.progress * 100).roundToInt(), map.state !is IncomingState.Loading)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setOngoing(true)
        .build()

    private fun stopped(map: IncomingMap) = builder(map)
        .setContentText(if (map.state == IncomingState.NoSpace) "Не хватает места на телефоне" else "Не докачалась. Продолжить можно в «Моих картах»")
        .setAutoCancel(true)
        .build()

    private fun builder(map: IncomingMap) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(app.meshmap.session.R.drawable.ic_session)
        .setContentTitle(map.name)
        .setContentIntent(context.openApp(ID))
        .setOnlyAlertOnce(true)

    private val IncomingState.isStopped get() = this == IncomingState.Failed || this == IncomingState.NoSpace

    private companion object {
        /** Первые два заняты игрой и вопросом о карте. */
        const val ID = 3
        const val CHANNEL = "downloads"
        const val PAUSE_MS = 1_000L
    }
}
