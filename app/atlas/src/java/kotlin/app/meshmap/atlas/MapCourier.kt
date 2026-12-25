package app.meshmap.atlas

import app.meshmap.files.PickedFile
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import app.meshmap.journal.warn
import app.meshmap.server.ServerFile
import app.meshmap.server.WebSocketServerLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/**
 * Скачивает карты, которые штаб отправил отряду, и кладёт их к своим.
 *
 * В папке [root] помнит, что уже скачано: карта, которую игрок удалил, сама не вернётся.
 */
public class MapCourier(
    private val root: File,
    private val server: WebSocketServerLink,
    private val maps: MyMaps,
    private val journal: Journal,
    scope: CoroutineScope,
) {
    private val taken = File(root, "taken.txt")

    init {
        scope.launch(Dispatchers.IO) {
            server.files.collectLatest { files -> files.filterNot { it.id in alreadyTaken() }.forEach { take(it) } }
        }
    }

    private suspend fun take(file: ServerFile) {
        root.mkdirs()
        // Имя приходит из сети, поэтому путь из него не строим.
        val copy = File(root, "incoming")
        repeat(ATTEMPTS) { attempt ->
            delay(attempt * RETRY_MS)
            try {
                server.download(file, copy)
                val added = maps.add(Received(file.name, copy))
                taken.appendText(file.id + "\n")
                journal.info(Part.Maps, "map_received", "Карта от сервера получена", "bytes" to file.bytes, "added" to (added != null))
                return
            } catch (error: IOException) {
                journal.warn(Part.Maps, "map_failed", "Карта от сервера не скачалась", "reason" to error::class.simpleName)
            } finally {
                copy.delete()
            }
        }
    }

    private fun alreadyTaken(): Set<String> = if (taken.exists()) taken.readLines().toSet() else emptySet()

    private class Received(override val name: String, private val file: File) : PickedFile {
        override val size: Long = file.length()

        override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) = file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            do {
                val count = input.read(buffer)
            } while (count >= 0 && onChunk(buffer, count))
        }
    }

    private companion object {
        const val ATTEMPTS = 5
        const val RETRY_MS = 5_000L
    }
}
