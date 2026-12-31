package app.meshmap.journal

import kotlin.experimental.ExperimentalNativeApi
import platform.Foundation.NSThread

/** Записывает падение приложения и отдаёт его дальше, системе. Падения в Swift и в ядре сюда не попадают. */
@OptIn(ExperimentalNativeApi::class)
public fun FileJournal.recordCrashes() {
    setUnhandledExceptionHook { error ->
        error(Part.App, "crash", "Приложение упало", error, "thread" to NSThread.currentThread.name)
        flush()
        // Сам обработчик приложение не останавливает: ошибка в корутине иначе прошла бы незамеченной.
        terminateWithUnhandledException(error)
    }
}
