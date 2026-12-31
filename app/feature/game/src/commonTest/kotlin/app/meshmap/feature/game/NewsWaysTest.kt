package app.meshmap.feature.game

import app.meshmap.design.Sign
import app.meshmap.engine.LinkState
import app.meshmap.engine.Player
import app.meshmap.engine.SquadPace
import app.meshmap.engine.Vitals
import kotlin.test.Test
import kotlin.test.assertEquals

class NewsWaysTest {
    private val now = 10_000_000L
    private val fresh = SquadPace().freshMs

    private fun ways(link: LinkState? = null, byBluetooth: Long? = null, byServer: Long? = null, onServer: Set<Long>? = emptySet()) =
        Player(2, vitals = Vitals.Alive, lastHeard = now, link = link, byBluetooth = byBluetooth, byServer = byServer)
            .newsWays(onServer, now, SquadPace())

    @Test
    fun directLinkShowsItsQuality() {
        assertEquals(NewsWays(Sign.LinkWeak, server = false), ways(LinkState.Weak, byBluetooth = now))
    }

    @Test
    fun newsThroughOthersHasItsOwnSign() {
        assertEquals(NewsWays(Sign.LinkRelay, server = false), ways(byBluetooth = now - fresh))
    }

    @Test
    fun bothWaysAreShownWhenPlayerIsOnServerToo() {
        assertEquals(NewsWays(Sign.LinkGood, server = true), ways(LinkState.Good, byBluetooth = now, onServer = setOf(2)))
    }

    @Test
    fun newsBroughtToServerByOthersCount() {
        assertEquals(NewsWays(null, server = true), ways(byServer = now))
    }

    @Test
    fun oldNewsAndLostServerDoNotCount() {
        val old = now - 2 * fresh
        assertEquals(NewsWays(null, server = false), ways(byBluetooth = old, byServer = old))
        assertEquals(NewsWays(null, server = false), ways(byServer = now, onServer = null))
    }
}
