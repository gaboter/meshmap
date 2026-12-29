package app.meshmap.geo

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.exp

/**
 * Куда человек смотрит, по телефону, который он держит или носит на себе.
 *
 * Пока на карту смотрят, ответ даёт сам телефон: он перед лицом. Когда его убрали на грудь или
 * в подсумок, как он там лежит, неизвестно, и направление меняется ровно на столько, на сколько
 * человек повернулся вокруг себя. Сложить телефон к груди или перевернуть его значит повернуть
 * его вокруг другой оси, поэтому стрелка при этом стоит на месте.
 *
 * Пока телефон убирали, он мог повернуться и сам. Эту ошибку исправляют первые же шаги: люди
 * обычно идут туда, куда смотрят.
 */
public class Gaze {

    /** Градусы от истинного севера. `null`, пока телефон ни разу не держали перед собой и с ним никуда не шли. */
    public var degrees: Double? = null
        private set

    private var last: Pose? = null

    /**
     * Телефон повернулся.
     *
     * @param seconds сколько прошло с прошлого раза
     * @param declination поправка от магнитного севера к истинному
     * @param watched карта на экране
     * @param course куда человек идёт, `null`, если стоит
     */
    public fun turned(pose: Pose, seconds: Double, declination: Double, watched: Boolean, course: Double?): Double? {
        val turn = last?.let(pose::turnSince) ?: 0.0
        last = pose
        val seen = pose.forward.takeIf { watched }?.plus(declination)
        val now = degrees?.plus(turn)
        degrees = when {
            seen != null -> now.towards(seen, seconds / TAKEN_OUT_S)
            course != null -> now.towards(course, seconds / WALKED_S)
            else -> now
        }?.mod(360.0)
        return degrees
    }

    /** Часть пути до цели: чем больше прошло времени, тем ближе. */
    private fun Double?.towards(goal: Double, time: Double): Double =
        if (this == null) goal else this + turn(this, goal) * (1 - exp(-time))

    private companion object {
        /** Телефон достали: стрелка плавно доворачивается за доли секунды. */
        const val TAKEN_OUT_S = 0.15

        /** На ходу человек оглядывается, и сразу верить курсу нельзя. */
        const val WALKED_S = 5.0
    }
}

/**
 * Положение телефона в пространстве.
 *
 * [rotation]: матрица 3×3 по строкам, которая переводит оси телефона в восток, магнитный север и верх.
 * [top]: где у телефона верх картинки.
 */
public class Pose(private val rotation: FloatArray, private val top: Edge) {

    /** Край телефона. У телефона, который держат прямо, верх картинки у края [Top]. */
    public enum class Edge(internal val column: Int, internal val sign: Int) { Top(1, 1), Right(0, 1), Bottom(1, -1), Left(0, -1) }

    /**
     * Куда смотрит человек, который смотрит в экран, градусы от магнитного севера.
     *
     * У лежащего телефона это верх картинки, у стоящего обратная сторона экрана, а у наклонённого
     * они показывают в одну сторону. `null`: экран стоит отвесно или картинка вверх ногами, так в него не смотрят.
     */
    public val forward: Double?
        get() {
            val screenUp = rotation[8]
            if (screenUp < STEEPEST || imageTop(2) < LOWEST_TOP) return null
            return bearing(east = screenUp * imageTop(0) - rotation[2], north = screenUp * imageTop(1) - rotation[5])
        }

    /** На сколько градусов по часовой телефон повернулся вокруг вертикали. Наклоны не считаются. */
    internal fun turnSince(earlier: Pose): Double {
        fun row(mine: Int, other: Int) = (0..2).sumOf { (rotation[3 * mine + it] * earlier.rotation[3 * other + it]).toDouble() }
        return atan2(row(0, 1) - row(1, 0), row(0, 0) + row(1, 1)) * 180 / PI
    }

    private fun imageTop(axis: Int): Float = rotation[3 * axis + top.column] * top.sign

    private fun bearing(east: Float, north: Float) = atan2(east, north).toDouble() * 180 / PI

    private companion object {
        /** Синус наибольшего наклона: круче 75° экран к лицу не держат. */
        const val STEEPEST = 0.26f

        /** Верх картинки может быть ниже её низа, но не больше чем на 20°. */
        const val LOWEST_TOP = -0.34f
    }
}
