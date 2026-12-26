package app.meshmap.session

import app.meshmap.engine.Game
import app.meshmap.engine.LinkState
import app.meshmap.engine.Player
import app.meshmap.engine.Recording
import app.meshmap.engine.Vitals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NoticeTest {
    private val found = GpsStatus.Found(14, 5.2)

    private fun player(id: Long, link: LinkState? = null, vitals: Vitals = Vitals.Alive, server: Boolean = false) =
        Player(id = id, vitals = vitals, link = link, server = server, lastHeard = 0)

    /** [linked] соседей на связи, ещё двое далеко и сервер, который человеком не считается. */
    private fun game(linked: Int = 5, vitals: Vitals = Vitals.Alive, lockedOut: Boolean = false) = Game(
        id = 1, name = "Отряд Северный", solo = false, code = "", me = 1, lockedOut = lockedOut, markers = emptyList(),
        players = listOf(player(1, vitals = vitals), player(2), player(3), player(4, LinkState.Good, server = true)) +
            List(linked) { player(10L + it, LinkState.Good) },
    )

    private fun text(game: Game, radio: RadioStatus = RadioStatus.Ready, gps: GpsStatus = found) =
        noticeOf(game, radio, gps, Recording()).text

    @Test
    fun oneLineSaysWhoIsNearAndWhetherThePlaceIsKnown() {
        assertEquals("На связи 5 человек · 14 спутников", text(game()))
        assertEquals("На связи 2 человека · 1 спутник", text(game(2), gps = GpsStatus.Found(1, 40.0)))
        assertEquals("Никого на связи · 14 спутников", text(game(0)))
        assertEquals("На связи 5 человек · ищем спутники", text(game(), gps = GpsStatus.Searching(3)))
        assertEquals("Код отряда сменился · 14 спутников", text(game(lockedOut = true)))
    }

    @Test
    fun oneLineNamesWhatIsOff() {
        assertEquals("Bluetooth выключен · 14 спутников", text(game(), RadioStatus.Off))
        assertEquals("На связи 5 человек · GPS выключен", text(game(), gps = GpsStatus.Off))
        assertEquals("Bluetooth и GPS выключены", text(game(), RadioStatus.Off, GpsStatus.Off))
        assertEquals("Bluetooth и GPS не разрешены", text(game(), RadioStatus.Denied, GpsStatus.Denied))
        assertEquals("Bluetooth выключен · GPS не разрешён", text(game(), RadioStatus.Off, GpsStatus.Denied))
    }

    @Test
    fun mapWithoutSquadTellsOnlyAboutTheTrack() {
        val notice = noticeOf(game(0).copy(name = "", solo = true), RadioStatus.Off, found, Recording(on = true))
        assertEquals("Трек пишется · 14 спутников", notice.text)
        assertEquals("14 спутников, точность 5 м\nТрек пишется", notice.details)
        assertNull(notice.vitals)
    }

    @Test
    fun detailsExplainEverything() {
        assertEquals(
            "Вы ранены\nНа связи 5 человек, всего в отряде 8\n14 спутников, точность 5 м\nТрек пишется",
            noticeOf(game(vitals = Vitals.Wounded), RadioStatus.Ready, found, Recording(on = true)).details,
        )
        assertEquals(
            "Никого на связи, подойдите к своим\nИщем спутники, нужно открытое небо\nТрек не пишется: нет места",
            noticeOf(game(0), RadioStatus.Ready, GpsStatus.Searching(0), Recording(on = true, failed = true)).details,
        )
    }
}
