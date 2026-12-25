package app.meshmap.design

import kotlin.test.Test
import kotlin.test.assertEquals

class PercentSliderTest {

    @Test
    fun `Ручка стоит под пальцем и не выходит за края`() {
        fun at(x: Int) = percentAt(x.toFloat(), width = 248f, thumb = 48f)
        assertEquals(listOf(0, 0, 50, 100, 100), listOf(-10, 24, 124, 224, 300).map(::at))
    }
}
