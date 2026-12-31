package app.meshmap.atlas

import app.meshmap.files.PickedFile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import okio.FileSystem
import okio.Path

@OptIn(ExperimentalUuidApi::class)
internal fun temporaryFolder(): Path =
    (FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "meshmap-${Uuid.random()}").also(files::createDirectories)

internal fun Path.bytes(): ByteArray = files.read(this) { readByteArray() }

internal fun Path.text(): String = files.read(this) { readUtf8() }

internal fun Path.put(bytes: ByteArray) {
    files.write(this) { write(bytes) }
}

internal fun Path.put(text: String) = put(text.encodeToByteArray())

internal class Memory(override val name: String, private val bytes: ByteArray) : PickedFile {
    override val size = bytes.size.toLong()
    override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) {
        onChunk(bytes, bytes.size)
    }
}
