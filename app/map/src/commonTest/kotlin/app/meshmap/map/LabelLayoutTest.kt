package app.meshmap.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.meshmap.engine.Place
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LabelLayoutTest {

    private val label = Size(60f, 18f)

    @Test
    fun lonely_label_is_on_the_right() {
        assertEquals(listOf(LabelPlace(LabelSide.Right, 24f)), placeLabels(listOf(LabelledSign(Offset(0f, 0f), label, gap = { 24f }))))
    }

    @Test
    fun neighbour_moves_to_the_free_side() {
        val signs = listOf(LabelledSign(Offset(0f, 0f), label, gap = { 24f }), LabelledSign(Offset(50f, 0f), label, gap = { 24f }))
        assertEquals(listOf(LabelSide.Left, LabelSide.Right), placeLabels(signs).map { it?.side })
    }

    @Test
    fun label_of_the_selected_unit_is_outside_the_ring() {
        val unit = MapUnit(1, Place(60.0, 30.0), heading = 90.0)
        assertTrue(MapScene(selection = unit.place).labelGap(unit, LabelSide.Left, bearing = 0.0) > 30f)
    }

    @Test
    fun label_makes_room_for_the_nose() {
        val unit = MapUnit(1, Place(60.0, 30.0), heading = 90.0)
        fun far(bearing: Double) = LabelSide.entries.filter { MapScene().labelGap(unit, it, bearing) == MapScene.NOSE_GAP }
        assertEquals(listOf(LabelSide.Right), far(bearing = 0.0))
        assertEquals(listOf(LabelSide.Above), far(bearing = 90.0))
    }

    @Test
    fun label_without_room_disappears() {
        val around = listOf(Offset(40f, 0f), Offset(-40f, 0f), Offset(0f, 34f), Offset(0f, -34f)).map { LabelledSign(it, null) }
        assertNull(placeLabels(listOf(LabelledSign(Offset(0f, 0f), label, gap = { 24f })) + around).first())
    }
}
