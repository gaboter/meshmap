package app.meshmap.atlas

import androidx.compose.ui.graphics.ImageBitmap
import app.meshmap.engine.Game
import app.meshmap.engine.Place
import app.meshmap.files.compress
import app.meshmap.journal.Journal
import app.meshmap.server.MapServer
import app.meshmap.server.ServerFile
import app.meshmap.server.ServerStatus
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.Path
import okio.Path.Companion.toPath

/** То, для чего нужен компьютер: настоящие картинки, чужая читалка zip, старые файлы. */
class PictureFilesTest {
    private val folder = temporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val maps = FileMaps(folder, readTiles = { null }, scope)

    @AfterTest
    fun cleanUp() = folder.remove()

    @Test
    fun `placed picture survives as kmz`() = runBlocking {
        val picture = checkNotNull(ImageBitmap(64, 32).compress(100_000))
        assertTrue(maps.startDraft(Memory("озеро.webp", picture)))
        assertEquals("озеро", maps.draft.value?.name)
        val corners = listOf(Place(60.2, 30.0), Place(60.2, 30.4), Place(60.0, 30.4), Place(60.0, 30.0))
        val saved = assertNotNull(maps.saveDraft("Озеро & лес", corners))
        val shared = assertNotNull(maps.sourceOf(saved.id)).toPath()
        assertEquals("Озеро & лес.kmz", shared.name)

        val again = assertNotNull(maps.add(Memory(shared.name, shared.bytes())))
        assertEquals(corners, again.drawing.images.single().corners)
        assertNotNull(again.thumbnail)

        val reopened = FileMaps(folder, { null }, scope).maps.first { it.size == 2 }
        assertEquals(setOf(saved.id, again.id), reopened.map { it.id }.toSet())
        assertTrue(reopened[0].drawing.images.single().file.toPath().isFile)
    }

    /** Таким способом архив пишет iPhone. */
    @Test
    fun `stored archive opens with the reader of Android`() {
        val content = mapOf("doc.kml" to "<kml/>".toByteArray(), "files/карта" to ByteArray(150_000) { (it % 13).toByte() }, "пусто" to ByteArray(0))
        val target = folder / "a.kmz"
        val sums = mutableMapOf<Long, CRC32>()
        writeStoredZip(target, content.mapValues { (_, bytes) -> { Buffer().write(bytes) } }) { before, bytes, count ->
            val sum = if (before == 0L) CRC32() else checkNotNull(sums[before])
            sum.update(bytes, 0, count)
            sum.value.also { sums[it] = sum }
        }
        ZipFile(target.toFile()).use { zip ->
            assertEquals(content.keys, zip.entries().toList().map { it.name }.toSet())
            content.forEach { (name, bytes) ->
                val entry = zip.getEntry(name)
                assertContentEquals(bytes, zip.getInputStream(entry).readBytes())
                assertEquals(CRC32().apply { update(bytes) }.value, entry.crc)
            }
        }
    }

    @Test
    fun `old leftovers are removed`() = runBlocking {
        val incoming = (folder / "incoming").apply { makeFolder() }
        val fresh = (incoming / "a.part").apply { put("а") }
        val old = (incoming / "b.part").apply { put("а"); toFile().setLastModified(1_000) }
        MapCourier(incoming, NoServer, maps, MutableStateFlow<Game?>(null), { null }, Journal.Silent, scope)
        while (old.isFile) delay(5)
        assertTrue(fresh.isFile)
    }

    private object NoServer : MapServer {
        override val status = MutableStateFlow<ServerStatus?>(null)
        override val files = MutableStateFlow(emptyList<ServerFile>())
        override suspend fun download(file: ServerFile, into: Path, onProgress: (bytes: Long) -> Unit) = Unit
    }
}
