package app.meshmap.markers

import app.meshmap.engine.MarkerKind
import app.meshmap.files.PickedFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM

class MarkerKitTest {

    private val files = FileSystem.SYSTEM

    @OptIn(ExperimentalUuidApi::class)
    private val folder = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "meshmap-kit-${Uuid.random()}"
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun cleanUp() {
        files.deleteRecursively(folder)
    }

    private val flag = Choice.Own("1", "Штаб")
    private val water = Choice.Own("2", "Вода")
    private val infantry = Choice.Common(MarkerKind.Infantry)
    private val ammo = Choice.Common(MarkerKind.Ammo)

    @Test
    fun `new marker waits in the list even if the wheel has room`() {
        val kit = MarkerKit.Default.toSpare(ammo).add(flag)
        assertEquals(7, kit.wheel.size)
        assertEquals(listOf(ammo, flag), kit.spare)
    }

    @Test
    fun `markers of the wheel swap places`() {
        val kit = MarkerKit.Default.place(infantry, slot = 7)
        assertEquals(listOf<Choice>(ammo, infantry), listOf(kit.wheel.first(), kit.wheel.last()))
        assertEquals(MarkerKit.Default, MarkerKit.Default.place(infantry, slot = 0))
    }

    @Test
    fun `marker from the list replaces another one or takes the empty place`() {
        val full = MarkerKit.Default.add(flag)
        val replaced = full.place(flag, slot = 7)
        assertEquals(flag, replaced.wheel.last())
        assertEquals(listOf<Choice>(ammo), replaced.spare)
        assertEquals(full, full.place(flag, slot = 8))

        val roomy = full.toSpare(ammo).place(flag, slot = 7)
        assertEquals(flag, roomy.wheel.last())
        assertEquals(listOf<Choice>(ammo), roomy.spare)
    }

    @Test
    fun `wheel never gets smaller than two`() {
        val small = MarkerKit(listOf(flag, water), listOf(infantry, ammo))
        assertEquals(small, small.toSpare(flag))
        assertEquals(MarkerKit(listOf(infantry, ammo)), small.delete(listOf(flag, water)))
        assertEquals(MarkerKit(listOf(water, infantry), listOf(ammo)), small.delete(listOf(flag)))
    }

    @Test
    fun `kit is saved and shared`() = runBlocking {
        val kits = FileMarkerKits(folder, scope)
        kits.add("Штаб", byteArrayOf(1, 2, 3))
        val path = kits.export(kits.kit.value.own)
        // Запись на диск идёт следом, дожидаемся её.
        while (!files.exists(folder / "kit.json")) delay(5)

        val again = FileMarkerKits(folder, scope)
        assertEquals("Штаб", again.kit.value.own.single().title)
        assertContentEquals(byteArrayOf(1, 2, 3), again.picture(again.kit.value.own.single().id))
        val shared = object : PickedFile {
            override val name = "метки.meshmap"
            override val size = null
            override fun read(onChunk: (bytes: ByteArray, count: Int) -> Boolean) {
                files.read(path.toPath()) { readByteArray() }.let { onChunk(it, it.size) }
            }
        }
        assertTrue(again.open(shared))
        assertEquals("Штаб", again.opened.value.single().title)
    }
}
