package app.meshmap.feature.game

import app.meshmap.design.distanceTo
import app.meshmap.engine.Game
import app.meshmap.engine.Place
import app.meshmap.engine.Player
import app.meshmap.engine.Vitals
import app.meshmap.geo.bearingTo
import kotlin.test.Test
import kotlin.test.assertEquals

class AheadTest {
    private val start = Place(60.0, 30.0)

    private fun walked(seconds: Int, course: Double? = 90.0, speed: Double = 1.5, id: Long = 2): Place {
        val player = Player(id = id, vitals = Vitals.Alive, place = start, heading = 200.0, course = course, speed = speed, placeAt = 0, lastHeard = 0)
        val game = Game(id = 7, name = "", solo = false, code = "", me = 1, players = listOf(player), markers = emptyList())
        return checkNotNull(game.ahead(now = seconds * 1000L).players.single().place)
    }

    @Test
    fun walkingFighterKeepsMovingBetweenMessages() {
        assertEquals(15.0, start.distanceTo(walked(seconds = 10)), 0.1)
        assertEquals(90.0, start.bearingTo(walked(seconds = 10)), 0.5)
    }

    @Test
    fun silentFighterStopsAndThenReturnsToWhereHeWasHeard() {
        assertEquals(45.0, start.distanceTo(walked(seconds = 50)), 0.1)
        assertEquals(start, walked(seconds = 61))
    }

    @Test
    fun othersStayWhereTheyWereHeard() {
        assertEquals(start, walked(seconds = 10, course = null))
        assertEquals(start, walked(seconds = 10, speed = 0.0))
        assertEquals(start, walked(seconds = 10, id = 1))
    }
}
