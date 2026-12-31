package app.meshmap.markers

import app.meshmap.files.PickedFile
import app.meshmap.files.readAll
import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.SYSTEM

/** Набор меток в папке [root]: `kit.json` и по файлу на каждый свой рисунок. */
public class FileMarkerKits(private val root: Path, private val scope: CoroutineScope) : MarkerKits {

    @Serializable
    private data class KitFile(val meshmap: String, val markers: List<Item>) {
        /** [picture] в Base64. */
        @Serializable
        data class Item(val title: String, val picture: String)
    }

    private val files = FileSystem.SYSTEM
    private val base64 = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
    private val json = Json { ignoreUnknownKeys = true }
    private val disk = Dispatchers.IO.limitedParallelism(1)

    override val kit: MutableStateFlow<MarkerKit> = MutableStateFlow(read())
    override val opened: MutableStateFlow<List<SharedMarker>> = MutableStateFlow(emptyList())

    override fun picture(id: String): ByteArray? = file(id).takeIf(files::exists)?.let { path -> files.read(path) { readByteArray() } }

    override fun save(kit: MarkerKit) {
        val removed = this.kit.value.own - kit.own.toSet()
        this.kit.value = kit
        scope.launch(disk) {
            files.createDirectories(root)
            files.write(root / KIT) { writeUtf8(json.encodeToString(MarkerKit.serializer(), kit)) }
            removed.forEach { files.delete(file(it.id)) }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun add(title: String, picture: ByteArray) {
        val id = Uuid.random().toString()
        withContext(disk) {
            files.createDirectories(root)
            files.write(file(id)) { write(picture) }
        }
        save(kit.value.add(Choice.Own(id, title)))
    }

    override suspend fun export(markers: List<Choice.Own>): String = withContext(disk) {
        val items = markers.mapNotNull { marker ->
            picture(marker.id)?.let { KitFile.Item(marker.title, base64.encode(it)) }
        }
        val target = root / "shared" / "метки.meshmap"
        files.createDirectories(root / "shared")
        files.write(target) { writeUtf8(json.encodeToString(KitFile.serializer(), KitFile(FORMAT, items))) }
        target.toString()
    }

    override suspend fun open(file: PickedFile): Boolean = withContext(disk) {
        opened.value = try {
            val text = file.readAll(MAX_KIT_BYTES)?.decodeToString() ?: return@withContext false
            val kit = json.decodeFromString(KitFile.serializer(), text)
            if (kit.meshmap != FORMAT) return@withContext false
            kit.markers.map { SharedMarker(it.title, base64.decode(it.picture)) }
                .filter { it.picture.size <= MarkerKits.PICTURE_BYTES }
        } catch (_: IllegalArgumentException) {
            return@withContext false
        } catch (_: IOException) {
            return@withContext false
        }
        opened.value.isNotEmpty()
    }

    private fun read(): MarkerKit {
        val file = (root / KIT).takeIf(files::exists) ?: return MarkerKit.Default
        return try {
            json.decodeFromString(MarkerKit.serializer(), files.read(file) { readUtf8() })
        } catch (_: IllegalArgumentException) {
            MarkerKit.Default
        }
    }

    private fun file(id: String) = root / "$id.webp"

    private companion object {
        const val KIT = "kit.json"
        const val FORMAT = "markers-1"
        const val MAX_KIT_BYTES = 5 * 1024 * 1024
    }
}
