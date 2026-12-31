package app.meshmap.server

import java.nio.ByteBuffer
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import okio.Buffer
import okio.IOException

class SealTest {
    private val key = ByteArray(32) { it.toByte() }
    private val seal = Seal(Base64.getEncoder().encodeToString(key))

    @Test
    fun onlyTheRightKeyOpensTheSeal() {
        val sealed = seal.close("привет".encodeToByteArray())
        assertEquals("привет", seal.open(sealed)?.decodeToString())
        assertNull(Seal(Base64.getEncoder().encodeToString(ByteArray(32))).open(sealed))
    }

    @Test
    fun fileIsAssembledFromPartsAndCannotBeCutShort() {
        val sealed = sealedFile(key, listOf("одна ".encodeToByteArray(), "карта".encodeToByteArray()))
        val plain = Buffer().also { plain -> seal.openFile(Buffer().write(sealed)) { plain.write(it) } }.readByteArray()
        assertContentEquals("одна карта".encodeToByteArray(), plain)

        val firstPart = sealed.copyOf(4 + ByteBuffer.wrap(sealed).int)
        assertFailsWith<IOException> { seal.openFile(Buffer().write(firstPart)) {} }
    }
}
