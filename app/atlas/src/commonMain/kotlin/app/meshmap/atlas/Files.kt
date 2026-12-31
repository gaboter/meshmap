package app.meshmap.atlas

import okio.FileSystem
import okio.HashingSource
import okio.IOException
import okio.Path
import okio.SYSTEM
import okio.blackholeSink
import okio.buffer
import okio.use

internal val files: FileSystem get() = FileSystem.SYSTEM

/** Сколько байт ещё поместится туда, где лежит папка. */
internal expect fun freeSpace(folder: Path): Long

internal val Path.isFile: Boolean get() = files.metadataOrNull(this)?.isRegularFile == true

/** 0, если файла нет. */
internal val Path.length: Long get() = files.metadataOrNull(this)?.size ?: 0

/** Если папка не создалась, об этом скажет запись в неё. */
internal fun Path.makeFolder(): Unit = try {
    files.createDirectories(this)
} catch (_: IOException) {
}

/** Файл или папка целиком. То, что не удалилось, приложению не мешает. */
internal fun Path.remove(): Unit = try {
    files.deleteRecursively(this)
} catch (_: IOException) {
}

/** SHA-256 содержимого, 64 строчных шестнадцатеричных знака. */
internal fun Path.fingerprint(): String = HashingSource.sha256(files.source(this)).use { hashing ->
    hashing.buffer().readAll(blackholeSink())
    hashing.hash.hex()
}
