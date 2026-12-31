package app.meshmap.journal

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import okio.FileSystem
import okio.SYSTEM

class FileJournalTest {
    private val disk = FileSystem.SYSTEM
    private val folder = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "journal${Random.nextLong()}"
    private var clock = 1_000L
    private val journal = FileJournal(folder) { clock }

    @AfterTest
    fun cleanUp() {
        disk.deleteRecursively(folder)
    }

    private fun text() = disk.read(journal.export(folder / "out/all.txt")) { readUtf8() }

    @Test
    fun secretsNeverReachTheDisk() {
        val key = "Zm9vYmFyYmF6cXV4Zm9vYmFyYmF6cXV4Zm9vYmFyYmE="
        journal.warn(Part.Core, "bad", "Не открылся MESHMAP1:abc~def по https://a.b/#x", "at" to "60.123456, 30.5", "key" to key)
        val line = text()
        listOf("abc", "def", "a.b", "60.12", key).forEach { assertFalse(it in line, it) }
        assertContains(line, """"part":"core","event":"bad"""")
    }

    @Test
    fun repeatedTroubleTakesOneLine() {
        repeat(5) { journal.warn(Part.Gps, "silent", "Приёмник молчит") }
        clock += 60_000
        journal.info(Part.Gps, "found", "Место найдено")
        val lines = text().trim().lines()
        assertEquals(3, lines.size)
        assertContains(lines[1], """"repeats":"4"""")
    }

    @Test
    fun sentPiecesAreNotSentAgainButStayInTheExport() {
        journal.info(Part.App, "one", "Первое")
        val piece = journal.unsent().single()
        assertContains(piece.read().decodeToString(), "Первое")
        journal.markSent(piece)
        journal.info(Part.App, "two", "Второе")
        assertContains(journal.unsent().single().read().decodeToString(), "Второе")
        assertContains(text(), "Первое")
    }

    @Test
    fun oldPiecesGiveWayToNewOnes() {
        repeat(4_000) {
            clock += 20_000
            journal.info(Part.App, "event$it", "ы".repeat(500))
        }
        journal.flush()
        assertTrue(disk.listRecursively(folder).sumOf { disk.metadata(it).size ?: 0 } <= 2 * 1024 * 1024)
        assertContains(text(), "event3999")
    }
}
