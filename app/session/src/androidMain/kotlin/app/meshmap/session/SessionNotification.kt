package app.meshmap.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.meshmap.engine.Vitals

/** Что открыть в приложении по кнопке уведомления. */
public enum class NotificationPage {
    Vitals;

    public companion object {
        private const val EXTRA = "page"

        /** `null`: приложение открыли не кнопкой. */
        public fun of(intent: Intent): NotificationPage? = entries.find { it.name == intent.getStringExtra(EXTRA) }

        internal fun intent(context: Context, page: NotificationPage?): Intent? =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.putExtra(EXTRA, page?.name)
    }
}

/** Рисует уведомление игры. */
internal class SessionNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun build(notice: Notice?): Notification {
        val channel = context.getString(R.string.session_channel)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, channel, NotificationManager.IMPORTANCE_LOW))
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_session)
            .setContentTitle(notice?.title?.ifBlank { null } ?: channel)
            .setContentIntent(open(null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (notice != null) {
            builder.setContentText(notice.text).setStyle(NotificationCompat.BigTextStyle().bigText(notice.details))
            notice.vitals?.let { now ->
                Vitals.entries.filter { it != now && (it != Vitals.Wounded || now != Vitals.Dead) }.forEach { builder.addAction(button(it)) }
            }
            builder.addAction(quit())
        }
        return builder.build()
    }

    fun show(notice: Notice) = manager.notify(ID, build(notice))

    private fun button(vitals: Vitals): NotificationCompat.Action {
        val title = when (vitals) {
            Vitals.Alive -> R.string.session_alive
            Vitals.Wounded -> R.string.session_wounded
            Vitals.Dead -> R.string.session_dead
        }
        return action(title, vitals.ordinal, Intent(VITALS_ACTION).putExtra(VITALS, vitals.name))
    }

    /** Телефон выходит из сети, игрок остаётся в отряде. */
    private fun quit() = action(R.string.session_quit, 0, Intent(QUIT_ACTION))

    /** Случайное нажатие через карман ничего не меняет: сначала телефон надо разблокировать. */
    private fun action(title: Int, code: Int, intent: Intent): NotificationCompat.Action {
        val pending = PendingIntent.getBroadcast(context, code, intent.setPackage(context.packageName), FLAGS)
        return NotificationCompat.Action.Builder(0, context.getString(title), pending).setAuthenticationRequired(true).build()
    }

    private fun open(page: NotificationPage?): PendingIntent? = NotificationPage.intent(context, page)
        ?.let { PendingIntent.getActivity(context, page?.ordinal ?: NotificationPage.entries.size, it, FLAGS) }

    companion object {
        const val ID = 1
        const val VITALS = "vitals"
        const val VITALS_ACTION = "app.meshmap.session.VITALS"
        const val QUIT_ACTION = "app.meshmap.session.QUIT"
        private const val CHANNEL = "session"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
