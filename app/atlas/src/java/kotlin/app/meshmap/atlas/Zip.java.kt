package app.meshmap.atlas

import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okio.Path
import okio.Source
import okio.buffer
import okio.sink

internal actual fun writeZip(target: Path, entries: Map<String, () -> Source>): Unit = files.write(target) {
    ZipOutputStream(outputStream()).use { zip ->
        entries.forEach { (name, open) ->
            zip.putNextEntry(ZipEntry(name))
            open().buffer().use { it.readAll(zip.sink()) }
        }
    }
}
