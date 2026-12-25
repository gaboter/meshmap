package app.meshmap.session

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.meshmap.engine.Vitals
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.error
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** Держит приложение живым с погашенным экраном, пока идёт игра, и показывает её уведомление. */
public class Presence(private val context: Context, private val journal: Journal) {
    private val service = Intent(context, SessionService::class.java)
    private val notification = SessionNotification(context)
    private val pressed = Channel<Vitals>(Channel.UNLIMITED)
    private val quit = Channel<Unit>(Channel.CONFLATED)
    private var notice: Notice? = null
    private var failed = false

    /** Состояние, которое игрок выбрал кнопкой уведомления. */
    public val vitals: Flow<Vitals> = pressed.receiveAsFlow()

    /** Игрок нажал «Выключить» в уведомлении. */
    public val quits: Flow<Unit> = quit.receiveAsFlow()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onPressed(intent)
        }
        val filter = IntentFilter().apply {
            addAction(SessionNotification.VITALS_ACTION)
            addAction(SessionNotification.QUIT_ACTION)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** `null`: игры нет, фоновая работа не нужна. */
    public fun show(notice: Notice?) {
        this.notice = notice
        when {
            notice == null -> context.stopService(service)
            SessionService.runningTypes == null -> start(notice)
            else -> notification.show(notice)
        }
    }

    /** Игрок открыл приложение или что-то разрешил: службе могли стать доступны новые типы работы. */
    public fun refresh() {
        notice?.takeIf { SessionService.runningTypes != SessionService.allowedTypes(context) }?.let(::start)
    }

    /** Останавливает службу и закрывает приложение целиком. */
    internal fun turnOff() {
        context.stopService(service)
        // Если закрыться раньше службы, система решит, что она упала, и запустит нас снова.
        val deadline = SystemClock.uptimeMillis() + FAREWELL_MS
        while (SessionService.runningTypes != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(CHECK_MS)
        context.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() }
        SystemClock.sleep(CHECK_MS)
        Process.killProcess(Process.myPid())
    }

    private fun start(notice: Notice) {
        // Android 14 роняет приложение, если запустить службу без единого разрешения.
        if (SessionService.allowedTypes(context) == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        SessionService.notice = notice
        try {
            ContextCompat.startForegroundService(context, service)
            failed = false
        } catch (error: IllegalStateException) {
            // Из фона службу не запустить. Попробуем ещё раз при следующем изменении.
            if (!failed) journal.error(Part.App, "service_not_started", "Служба не запустилась", error)
            failed = true
        }
    }

    /** До Android 12 кнопка срабатывает и на заблокированном телефоне, поэтому там открываем приложение. */
    private fun onPressed(intent: Intent) {
        val vitals = intent.getStringExtra(SessionNotification.VITALS)?.let(Vitals::valueOf)
        val unguarded = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
        when {
            unguarded && context.getSystemService(KeyguardManager::class.java).isKeyguardLocked ->
                NotificationPage.intent(context, NotificationPage.Vitals.takeIf { vitals != null })?.let(context::startActivity)
            vitals != null -> pressed.trySend(vitals)
            intent.action == SessionNotification.QUIT_ACTION -> quit.trySend(Unit)
        }
    }

    private companion object {
        const val FAREWELL_MS = 2_000L
        const val CHECK_MS = 50L
    }
}
