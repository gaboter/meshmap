package app.meshmap.atlas

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeedMeterTest {
    private var now = 0L
    private val meter = SpeedMeter { now }

    private fun speed(progress: Float): Long? {
        val map = IncomingMap("a", "a.kmz", bytes = 1_000_000, onServer = true, IncomingState.Loading(progress))
        return (meter.measure(listOf(map)).single().state as IncomingState.Loading).speed
    }

    @Test
    fun `speed appears after a second and falls to zero when nothing comes`() {
        assertEquals(null, speed(0.5f))
        now = 500
        assertEquals(null, speed(0.55f))
        now = 1_000
        assertEquals(100_000, speed(0.6f)!!, 1)
        now = 7_000
        speed(0.6f)
        now = 13_000
        assertEquals(0, speed(0.6f))
    }

    @Test
    fun `pause starts the count again`() {
        speed(0.1f)
        now = 60_000
        meter.measure(emptyList())
        assertEquals(null, speed(0.9f))
    }

    private fun assertEquals(expected: Long, actual: Long, tolerance: Long) = assertEquals(true, actual in expected - tolerance..expected + tolerance)
}
