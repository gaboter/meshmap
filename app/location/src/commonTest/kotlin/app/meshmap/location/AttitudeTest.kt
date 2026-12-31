package app.meshmap.location

import app.meshmap.geo.Pose
import app.meshmap.geo.Pose.Edge
import app.meshmap.geo.turnBetween
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Оси телефона здесь записаны так, как их отдаёт iPhone: север, запад, верх. */
class AttitudeTest {
    private val north = listOf(1.0, 0.0, 0.0)
    private val west = listOf(0.0, 1.0, 0.0)
    private val up = listOf(0.0, 0.0, 1.0)
    private val south = -north
    private val east = -west

    private operator fun List<Double>.unaryMinus() = map { -it }

    /** Посередине между двумя направлениями: телефон наклонён на 45°. */
    private infix fun List<Double>.between(other: List<Double>) = zip(other) { a, b -> (a + b) / sqrt(2.0) }

    private fun pose(right: List<Double>, top: List<Double>, screen: List<Double>, imageTop: Edge = Edge.Top) =
        Pose(eastNorthUp((right + top + screen).toDoubleArray()), imageTop)

    private fun assertLooks(expected: Double, pose: Pose) =
        assertEquals(0.0, turnBetween(expected, assertNotNull(pose.forward)), 0.01, "${pose.forward}")

    /** Лежит экраном вверх, верхом на север: оси телефона совпадают с востоком, севером и верхом. */
    @Test
    fun phone_on_the_table_facing_north_is_not_turned() {
        val matrix = eastNorthUp((east + north + up).toDoubleArray())
        assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), FloatArray(9) { matrix[it] + 0f })
    }

    @Test
    fun phone_on_the_table_looks_where_its_top_points() {
        assertLooks(0.0, pose(right = east, top = north, screen = up))
        assertLooks(90.0, pose(right = south, top = east, screen = up))
        assertLooks(180.0, pose(right = west, top = south, screen = up))
        assertLooks(270.0, pose(right = north, top = west, screen = up))
    }

    @Test
    fun raised_phone_looks_away_from_the_face() {
        assertLooks(90.0, pose(right = south, top = east between up, screen = up between west))
        assertLooks(180.0, pose(right = west, top = south between up, screen = up between north))
    }

    /** Набок влево: верх картинки у правого края, а верх телефона смотрит влево от человека. */
    @Test
    fun phone_on_its_side_looks_away_from_the_face_too() {
        assertLooks(90.0, pose(right = east between up, top = north, screen = up between west, Edge.Right))
        assertLooks(90.0, pose(right = -(east between up), top = south, screen = up between west, Edge.Left))
    }

    @Test
    fun upright_phone_does_not_tell_where_the_fighter_looks() {
        assertNull(pose(right = east, top = up, screen = south).forward)
    }
}
