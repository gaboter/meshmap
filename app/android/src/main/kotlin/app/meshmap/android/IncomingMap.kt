package app.meshmap.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.MapQuestion
import app.meshmap.design.formatSize
import app.meshmap.feature.maps.MapQuestionDialog
import app.meshmap.feature.maps.title
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Боец прислал карту: спрашиваем поверх любого экрана. */
@Composable
internal fun AskAboutMap(incoming: IncomingMaps) {
    val question = incoming.question.collectAsStateWithLifecycle().value ?: return
    MapQuestionDialog(
        question = question,
        onDownload = { incoming.download(question.id) },
        onDecline = { incoming.decline(question.id) },
        onPostpone = { incoming.postpone(question.id) },
    )
}

/** Тот же вопрос уведомлением, когда приложения нет на экране. Без разрешения игрок увидит вопрос, когда вернётся. */
class MapNotification(private val context: Context, incoming: IncomingMaps, scope: CoroutineScope) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val onScreen = MutableStateFlow(false)

    init {
        scope.launch {
            combine(incoming.question, onScreen) { question, onScreen -> question.takeUnless { onScreen } }
                .distinctUntilChanged()
                .collect { question -> if (question == null) manager.cancel(ID) else show(question) }
        }
    }

    fun setOnScreen(visible: Boolean) {
        onScreen.value = visible
    }

    private fun show(question: MapQuestion) {
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.maps_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        manager.notify(ID, build(question))
    }

    private fun build(question: MapQuestion): Notification = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(app.meshmap.session.R.drawable.ic_session)
        .setContentTitle(question.title)
        .setContentText("${question.name}, ${formatSize(question.bytes)}")
        .setContentIntent(context.openApp(ID))
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .build()

    private companion object {
        /** Первый номер занят уведомлением игры. */
        const val ID = 2
        const val CHANNEL = "maps"
    }
}

/** Нажатие на уведомление открывает приложение там, где его оставили. */
internal fun Context.openApp(code: Int): PendingIntent? = packageManager.getLaunchIntentForPackage(packageName)
    ?.let { PendingIntent.getActivity(this, code, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
