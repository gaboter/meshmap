package app.meshmap.journal

/** Записывает падение приложения и отдаёт его дальше, системе. */
public fun FileJournal.recordCrashes() {
    val system = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        error(Part.App, "crash", "Приложение упало", error, "thread" to thread.name)
        flush()
        system?.uncaughtException(thread, error)
    }
}
