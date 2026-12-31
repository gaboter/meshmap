package app.meshmap.server

import app.meshmap.server.ServerStatus.Phase
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerTest {
    @Test
    fun homeAddressIsTriedFirst() {
        val far = "https://abc.example"
        val home = "http://192.168.1.20:47800"
        assertEquals(listOf(home, far), inOrder(listOf(far, home)))
        assertEquals(false, "http://172.200.1.1".isLocal)
    }

    @Test
    fun strangeAddressesAreSkipped() {
        val good = listOf("http://192.168.1.20:47800", "https://abc.example", "HTTPS://abc.example")
        val bad = listOf("не адрес", "", "ftp://abc.example", "http://", "192.168.1.20:47800")
        assertEquals(good, (good + bad).filter(::isUsable))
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
