package app.meshmap.server

import app.meshmap.server.ServerStatus.Phase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ServerTest {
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
        val plain = ByteArrayOutputStream().also { seal.openFile(ByteArrayInputStream(sealed), onPart = it::write) }.toByteArray()
        assertContentEquals("одна карта".encodeToByteArray(), plain)

        val firstPart = sealed.copyOf(4 + ByteBuffer.wrap(sealed).int)
        assertFailsWith<IOException> { seal.openFile(ByteArrayInputStream(firstPart)) {} }
    }

    @Test
    fun homeAddressIsTriedFirst() {
        val far = "https://abc.example"
        val home = "http://192.168.1.20:47800"
        assertEquals(listOf(home, far), inOrder(listOf(far, home)))
        assertEquals(false, "http://172.200.1.1".isLocal)
    }

    @Test
    fun qualityFollowsDelayBreaksAndSilence() {
        val now = 1_000_000L
        val online = ServerStatus(Phase.Online, since = now - 5_000, delay = 45, receivedAt = now - 1_000)
        assertEquals(ServerQuality.Good, online.quality(now))
        assertEquals(ServerQuality.Weak, online.copy(delay = 450).quality(now))
        assertEquals(ServerQuality.Weak, online.copy(brokenAt = now - 30_000).quality(now))
        assertEquals(ServerQuality.None, online.quality(now + 40_000))
        assertEquals(ServerQuality.None, online.copy(phase = Phase.Lost).quality(now))
    }
}
