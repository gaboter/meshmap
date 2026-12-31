package app.meshmap.design

import kotlin.test.Test
import kotlin.test.assertEquals
import platform.Foundation.NSTimeZone
import platform.Foundation.setDefaultTimeZone
import platform.Foundation.timeZoneForSecondsFromGMT

class LocalTimeTest {
    @Test
    fun timeIsShownInTheTimeZoneOfThePhone() {
        NSTimeZone.setDefaultTimeZone(NSTimeZone.timeZoneForSecondsFromGMT(3 * 3600))
        // 14 ноября 2023, 22:13 по Гринвичу.
        val time = localTime(1_700_000_000_000)
        assertEquals(listOf(2023, 11, 15, 1, 13), listOf(time.year, time.month, time.day, time.hour, time.minute))
    }
}
