package app.meshmap.feature.game

import app.meshmap.engine.Game
import app.meshmap.engine.Player
import app.meshmap.engine.Server
import app.meshmap.engine.ServerCard
import app.meshmap.engine.Vitals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServerNewsTest {
    private val players = listOf(
        Player(id = 1, callsign = "Лис", vitals = Vitals.Alive, lastHeard = 0),
        Player(id = 2, callsign = "Ворон", vitals = Vitals.Alive, lastHeard = 0),
    )

    private fun game(server: String? = null, sharedBy: Long? = 2, id: Long = 7) = Game(
        id = id, name = "", solo = false, code = "", me = 1, players = players, markers = emptyList(),
        server = server?.let { Server(ServerCard(it, "Штаб", emptyList(), ""), "", shared = true, sharedBy = sharedBy) },
    )

    @Test
    fun saysWhoConnectedTheSquad() {
        assertEquals("Ворон подключил отряд к серверу «Штаб»", serverNews(game(), game("a")))
        assertEquals("Ворон подключил отряд к серверу «Штаб»", serverNews(game("a"), game("b")))
        assertEquals("Отряд подключён к серверу «Штаб»", serverNews(game(), game("a", sharedBy = 99)))
    }

    @Test
    fun staysSilentWhenItIsNotNews() {
        assertNull(serverNews(null, game("a")))
        assertNull(serverNews(game(id = 6), game("a")))
        assertNull(serverNews(game("a"), game("a")))
        assertNull(serverNews(game(), game("a", sharedBy = 1)))
        assertNull(serverNews(game("a"), game()))
    }
}
