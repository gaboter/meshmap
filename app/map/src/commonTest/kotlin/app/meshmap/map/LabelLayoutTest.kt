package app.meshmap.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.meshmap.design.Sign
import app.meshmap.engine.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LabelLayoutTest {

    private val label = Size(60f, 18f)

    @Test
    fun lonely_label_is_on_the_right() {
        assertEquals(listOf<LabelSide?>(LabelSide.Right), placeLabels(listOf(LabelledSign(Offset(0f, 0f), label, gap = 24f))))
    }

    @Test
    fun neighbour_moves_to_the_free_side() {
        val signs = listOf(LabelledSign(Offset(0f, 0f), label, gap = 24f), LabelledSign(Offset(50f, 0f), label, gap = 24f))
        assertEquals(listOf<LabelSide?>(LabelSide.Left, LabelSide.Right), placeLabels(signs))
    }

    @Test
    fun label_of_the_selected_unit_is_outside_the_ring() {
        val near = MapUnit(1, Sign.Ally, Place(60.0, 30.0), heading = null, label = null)
        val far = MapUnit(2, Sign.Dead, Place(60.1, 30.0), heading = null, label = null)
        val calm = MapScene(units = listOf(near, far))
        assertTrue(calm.labelGap(near) < calm.labelGap(far))
        val selected = calm.copy(selection = near.place)
        assertTrue(selected.labelGap(near) > 30f)
        assertEquals(calm.labelGap(far), selected.labelGap(far))
    }

    @Test
    fun label_without_room_disappears() {
        val around = listOf(Offset(40f, 0f), Offset(-40f, 0f), Offset(0f, 34f), Offset(0f, -34f)).map { LabelledSign(it, null) }
        assertNull(placeLabels(listOf(LabelledSign(Offset(0f, 0f), label, gap = 24f)) + around).first())
    }
}
