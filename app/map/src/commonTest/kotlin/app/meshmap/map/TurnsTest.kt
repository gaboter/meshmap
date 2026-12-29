package app.meshmap.map

import app.meshmap.geo.turnBetween
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

class TurnsTest {
    private val turns = Turns()

    private fun steps(id: Long) = generateSequence { if (turns.step()) turns[id] else null }.toList()

    @Test
    fun turnsTheShortWayThroughNorth() {
        turns.aim(mapOf(1L to 350.0))
        turns.aim(mapOf(1L to 20.0))
        val way = steps(1)
        assertEquals(20.0, way.last())
        assertTrue(way.size in 5..12, "кадров ${way.size}")
        assertTrue(way.all { turnBetween(it, 5.0) <= 15.0 }, "$way")
    }

    @Test
    fun newcomerLooksTheRightWayAtOnce() {
        turns.aim(mapOf(1L to 90.0))
        turns.aim(mapOf(1L to 90.0, 2L to 200.0))
        assertEquals(200.0, turns[2])
        assertFalse(turns.step())
    }

    @Test
    fun goneFighterIsForgotten() {
        turns.aim(mapOf(1L to 90.0))
        turns.aim(emptyMap())
        assertNull(turns[1])
        assertFalse(turns.step())
    }

    @Test
    fun jumpNeedsNoSteps() {
        turns.aim(mapOf(1L to 90.0))
        turns.jump(mapOf(1L to 270.0))
        assertEquals(270.0, turns[1])
        assertFalse(turns.step())
    }

    @Test
    fun myArrowIgnoresShakyHandsAndFollowsTurns() = runBlocking {
        val arrow = MyArrow()
        arrow.follow(flowOf(null, 90.0))
        assertEquals(90.0, arrow.degrees)
        arrow.follow(flowOf(92.0, 88.5))
        assertEquals(90.0, arrow.degrees)
        arrow.follow(flowOf(100.0))
        assertEquals(100.0, arrow.degrees)
    }
}
