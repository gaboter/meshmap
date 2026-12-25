package app.meshmap.journal

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** Что за телефон и какая сборка. Больше ничего об устройстве не записываем. */
public data class DeviceInfo(val device: String, val system: String, val app: String) {
    public companion object {
        public fun of(context: Context): DeviceInfo {
            val app = context.packageManager.getPackageInfo(context.packageName, 0)
            return DeviceInfo(
                device = "${Build.MANUFACTURER} ${Build.MODEL}",
                system = "Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}",
                app = app.versionName.orEmpty(),
            )
        }
    }
}

/** Первая строка каждого запуска и то, почему приложение закрылось в прошлый раз. */
public fun Journal.recordStart(context: Context, info: DeviceInfo) {
    val exit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) lastExit(context) else null
    info(
        Part.App, "start", "Приложение запущено",
        "device" to info.device, "system" to info.system, "app" to info.app, "lastExit" to (exit ?: "неизвестно"),
    )
}

@Suppress("NewApi") // Проверено в recordStart.
private fun lastExit(context: Context): String? {
    val exit = context.getSystemService(ActivityManager::class.java)
        .getHistoricalProcessExitReasons(context.packageName, 0, 1)
        .firstOrNull() ?: return null
    val reason = when (exit.reason) {
        ApplicationExitInfo.REASON_CRASH -> "упало"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "упало в ядре или библиотеке"
        ApplicationExitInfo.REASON_ANR -> "зависло"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "системе не хватило памяти"
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "закрыл человек"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "система сочла расход слишком большим"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "изменились разрешения"
        else -> "причина ${exit.reason}"
    }
    return listOfNotNull(reason, exit.description, "${(System.currentTimeMillis() - exit.timestamp) / 1000} с назад").joinToString()
}
