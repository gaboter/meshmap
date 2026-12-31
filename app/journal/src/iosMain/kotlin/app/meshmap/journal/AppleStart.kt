package app.meshmap.journal

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.useContents
import okio.Path
import platform.Foundation.NSBundle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSFileProtectionNone
import platform.Foundation.NSProcessInfo
import platform.posix.uname
import platform.posix.utsname

/** Что за телефон и какая сборка. Больше ничего об устройстве не записываем. */
public data class DeviceInfo(val device: String, val system: String, val app: String) {
    public companion object {
        public fun current(): DeviceInfo = DeviceInfo(model(), system(), version())
    }
}

/** Первая строка каждого запуска. Почему приложение закрылось в прошлый раз, iPhone не говорит. */
public fun Journal.recordStart(info: DeviceInfo): Unit =
    info(Part.App, "start", "Приложение запущено", "device" to info.device, "system" to info.system, "app" to info.app)

/**
 * Журнал в [folder]. Пишется и с погашенным экраном, поэтому iPhone не должен закрывать его файлы вместе с телефоном.
 * Новые файлы получают защиту папки.
 */
@OptIn(ExperimentalForeignApi::class)
public fun openJournal(folder: Path): FileJournal {
    NSFileManager.defaultManager.run {
        createDirectoryAtPath(folder.toString(), withIntermediateDirectories = true, attributes = null, error = null)
        setAttributes(mapOf(NSFileProtectionKey to NSFileProtectionNone), ofItemAtPath = folder.toString(), error = null)
    }
    return FileJournal(folder)
}

/** Например, `iPhone12,3`. */
@OptIn(ExperimentalForeignApi::class)
private fun model(): String = memScoped {
    val names = alloc<utsname>()
    uname(names.ptr)
    names.machine.toKString()
}

@OptIn(ExperimentalForeignApi::class)
private fun system(): String = NSProcessInfo.processInfo.operatingSystemVersion.useContents {
    "iOS $majorVersion.$minorVersion" + if (patchVersion > 0) ".$patchVersion" else ""
}

private fun version() = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "неизвестно"
