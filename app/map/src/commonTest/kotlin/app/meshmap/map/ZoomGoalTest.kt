package app.meshmap.map

import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomGoalTest {

    private val goal = ZoomGoal(range = 2.0..20.0)

    @Test
    fun quick_presses_add_up() {
        assertEquals(16.0, goal.step(from = 15.0, by = 1.0))
        // Карта ещё едет: до 16 она не добралась.
        assertEquals(17.0, goal.step(from = 15.2, by = 1.0))
        assertEquals(16.0, goal.step(from = 15.9, by = -1.0))
    }

    @Test
    fun following_does_not_interrupt_zoom() {
        goal.step(from = 15.0, by = 1.0)
        assertEquals(16.0, goal.orElse(15.3))
    }

    @Test
    fun goal_stays_until_the_map_really_gets_there() {
        goal.step(from = 15.0, by = 1.0)
        goal.arrived(at = 15.95)
        assertEquals(16.0, goal.orElse(15.95))
        goal.arrived(at = 16.0)
        assertEquals(16.3, goal.orElse(16.3))
    }

    @Test
    fun fingers_cancel_the_goal() {
        goal.step(from = 15.0, by = 1.0)
        goal.forget()
        assertEquals(12.4, goal.orElse(12.4))
        assertEquals(13.4, goal.step(from = 12.4, by = 1.0))
    }

    @Test
    fun presses_beyond_the_limit_are_not_saved_up() {
        repeat(5) { goal.step(from = 19.5, by = 1.0) }
        assertEquals(19.0, goal.step(from = 20.0, by = -1.0))
    }
}
