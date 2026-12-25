package app.meshmap.markers

import app.meshmap.files.PickedFile
import app.meshmap.files.readAll
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Набор меток в папке [root]: `kit.json` и по файлу на каждый свой рисунок. */
public class FileMarkerKits(private val root: File, private val scope: CoroutineScope) : MarkerKits {

    @Serializable
    private data class KitFile(val meshmap: String, val markers: List<Item>) {
        /** [picture] в Base64. */
        @Serializable
        data class Item(val title: String, val picture: String)
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)

    override val kit: MutableStateFlow<MarkerKit> = MutableStateFlow(read())
    override val opened: MutableStateFlow<List<SharedMarker>> = MutableStateFlow(emptyList())

    override fun picture(id: String): ByteArray? = file(id).takeIf { it.isFile }?.readBytes()

    override fun save(kit: MarkerKit) {
        val removed = this.kit.value.own - kit.own.toSet()
        this.kit.value = kit
        scope.launch(disk) {
            root.mkdirs()
            File(root, KIT).writeText(json.encodeToString(MarkerKit.serializer(), kit))
            removed.forEach { file(it.id).delete() }
        }
    }

    override suspend fun add(title: String, picture: ByteArray) {
        val id = UUID.randomUUID().toString()
        withContext(disk) {
            root.mkdirs()
            file(id).writeBytes(picture)
        }
        save(kit.value.add(Choice.Own(id, title)))
    }

    override suspend fun export(markers: List<Choice.Own>): String = withContext(disk) {
        val items = markers.mapNotNull { marker ->
            picture(marker.id)?.let { KitFile.Item(marker.title, Base64.getEncoder().encodeToString(it)) }
        }
        val target = File(File(root, "shared").apply { mkdirs() }, "метки.meshmap")
        target.writeText(json.encodeToString(KitFile.serializer(), KitFile(FORMAT, items)))
        target.path
    }

    override suspend fun open(file: PickedFile): Boolean = withContext(disk) {
        opened.value = try {
            val text = file.readAll(MAX_KIT_BYTES)?.decodeToString() ?: return@withContext false
            val kit = json.decodeFromString(KitFile.serializer(), text)
            if (kit.meshmap != FORMAT) return@withContext false
            kit.markers.map { SharedMarker(it.title, Base64.getDecoder().decode(it.picture)) }
                .filter { it.picture.size <= MarkerKits.PICTURE_BYTES }
        } catch (_: IllegalArgumentException) {
            return@withContext false
        } catch (_: IOException) {
            return@withContext false
        }
        opened.value.isNotEmpty()
    }

    private fun read(): MarkerKit {
        val file = File(root, KIT).takeIf { it.isFile } ?: return MarkerKit.Default
        return try {
            json.decodeFromString(MarkerKit.serializer(), file.readText())
        } catch (_: IllegalArgumentException) {
            MarkerKit.Default
        }
    }

    private fun file(id: String) = File(root, "$id.webp")

    private companion object {
        const val KIT = "kit.json"
        const val FORMAT = "markers-1"
        const val MAX_KIT_BYTES = 5 * 1024 * 1024
    }
}
