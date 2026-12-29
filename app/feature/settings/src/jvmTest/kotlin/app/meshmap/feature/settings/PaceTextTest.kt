package app.meshmap.feature.settings

import app.meshmap.engine.Game
import app.meshmap.engine.Pace
import app.meshmap.engine.Player
import app.meshmap.engine.SquadPace
import app.meshmap.engine.Vitals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PaceTextTest {
    private val now = 10_000_000L

    private fun game(setBy: Long?, setAt: Long? = now) = Game(
        id = 7, name = "", solo = false, code = "", me = 1, captain = 2, pace = SquadPace(setBy = setBy, setAt = setAt),
        players = listOf(
            Player(1, vitals = Vitals.Alive, lastHeard = now),
            Player(2, vitals = Vitals.Alive, lastHeard = now - 59_000),
            Player(3, vitals = Vitals.Alive, lastHeard = now - 61_000),
            Player(50, server = true, vitals = Vitals.Alive, lastHeard = now),
        ),
        markers = emptyList(),
    )

    @Test
    fun `Одна строка описывает частоту`() {
        assertEquals("Место бойца раз в 5–30 с", Pace().summary)
        assertEquals("Место бойца раз в 5 с – 2 мин", Pace(everySecs = 120).summary)
        assertEquals("Место бойца раз в 15 с", Pace(everySecs = 15, pauseSecs = 15).summary)
    }

    @Test
    fun `Видно, кто и когда задал частоту`() {
        assertNull(game(setBy = null, setAt = null).paceAuthor(now))
        assertEquals("Задали вы, только что", game(setBy = 1).paceAuthor(now))
        assertEquals("Задал капитан, 5 мин назад", game(setBy = 2, setAt = now - 300_000).paceAuthor(now))
        assertEquals("Задал сервер, 2 ч назад", game(setBy = 50, setAt = now - 7_200_000).paceAuthor(now))
    }

    @Test
    fun `Себя и сервер среди тех, кто на связи, не считаем`() {
        assertEquals("1 из 2", game(setBy = null).reach(now))
    }
}
