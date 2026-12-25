package app.meshmap.session

import android.Manifest.permission
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Служба с постоянным уведомлением. Сама ничего не делает: пока она работает, система
 * не останавливает процесс, а значит и [DeviceSession] внутри него.
 */
public class SessionService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runningTypes = enterForeground(SessionNotification(this).build(notice))
        if (runningTypes == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            // Без этого процессор засыпает между пакетами и раз в секунду ядро уже не проснётся.
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "meshmap:session")
                .apply { acquire(MAX_GAME_MS) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runningTypes = null
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    /** Когда службу перезапускает сама система, тип «местоположение» может быть под запретом: тогда хотя бы связь. */
    private fun enterForeground(notification: Notification): Int? {
        val types = allowedTypes(this)
        val attempts = listOf(types, types and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION.inv()).distinct()
        return attempts.firstOrNull { attempt ->
            try {
                ServiceCompat.startForeground(this, SessionNotification.ID, notification, attempt)
                true
            } catch (error: SecurityException) {
                Log.w("meshmap.session", "Система не разрешила тип службы $attempt", error)
                false
            }
        }
    }

    internal companion object {
        /** С чем служба покажет уведомление. `null`, если её перезапустила система, а игра ещё не прочитана. */
        @Volatile var notice: Notice? = null

        /** Типы, с которыми служба сейчас работает. `null`: не работает. */
        @Volatile var runningTypes: Int? = null
            private set

        private const val MAX_GAME_MS = 7L * 24 * 60 * 60 * 1000

        /** Android 14 не запустит службу с типом, на который нет разрешения. */
        fun allowedTypes(context: Context): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
            fun isGranted(name: String) =
                ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED

            val location = isGranted(permission.ACCESS_FINE_LOCATION)
            val devices = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || isGranted(permission.BLUETOOTH_CONNECT)
            return (if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0) or
                (if (devices) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        }
    }
}
