package app.meshmap.feature.maps

import app.meshmap.atlas.MapMove
import app.meshmap.engine.Place
import app.meshmap.geo.Drawing
import app.meshmap.geo.Mercator
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Картинка меньше этого на экране не нужна никому, доли ширины мира. */
private const val MIN_WIDTH = 1e-8

/** Рамка вокруг одной точки или прямой линии: за неё надо суметь взяться. */
private const val MIN_FRAME = 1e-6

/**
 * Как картинка лежит на земле. Все размеры в долях ширины мира, как в [Mercator]: в них картинка не искажается.
 *
 * [aspect]: ширина к высоте. [turn]: поворот по часовой стрелке от севера, градусы.
 */
internal data class Placement(val x: Double, val y: Double, val width: Double, val aspect: Double, val turn: Double) {
    val height: Double get() = width / aspect
    val center: Place get() = Mercator.place(x, y)

    /** По часовой стрелке от левого верхнего. */
    val corners: List<Place> get() = Corner.entries.map { corner -> point(corner).let { (x, y) -> Mercator.place(x, y) } }

    fun moved(dx: Double, dy: Double): Placement = copy(x = x + dx, y = y + dy)

    fun scaled(factor: Double): Placement = copy(width = (width * factor).coerceIn(MIN_WIDTH, 1.0))

    fun turned(degrees: Double): Placement = copy(turn = (turn + degrees).mod(360.0))

    /** Тянут за угол: противоположный стоит на месте, пропорции сохраняются. */
    fun resized(corner: Corner, toX: Double, toY: Double): Placement {
        val (fixedX, fixedY) = point(corner.opposite)
        val (oldX, oldY) = point(corner)
        val diagonalX = oldX - fixedX
        val diagonalY = oldY - fixedY
        val share = ((toX - fixedX) * diagonalX + (toY - fixedY) * diagonalY) / (diagonalX * diagonalX + diagonalY * diagonalY)
        val factor = share.coerceIn(MIN_WIDTH / width, 1 / width)
        return copy(x = fixedX + diagonalX * factor / 2, y = fixedY + diagonalY * factor / 2, width = width * factor)
    }

    /** Поворачивает так, чтобы верх картинки смотрел на точку. */
    fun facing(toX: Double, toY: Double): Placement = copy(turn = (atan2(toX - x, y - toY) * 180 / PI).mod(360.0))

    /** Чем это положение отличается от [home]. `null`: ничем. */
    fun moveFrom(home: Placement): MapMove? {
        if (this == home) return null
        val still = MapMove(scale = width / home.width, turn = (turn - home.turn).mod(360.0), dx = 0.0, dy = 0.0)
        val (stillX, stillY) = still.point(home.x, home.y)
        return still.copy(dx = x - stillX, dy = y - stillY)
    }

    fun movedBy(move: MapMove): Placement {
        val (newX, newY) = move.point(x, y)
        return copy(x = newX, y = newY, width = width * move.scale, turn = (turn + move.turn).mod(360.0))
    }

    private fun point(corner: Corner): Pair<Double, Double> {
        val angle = turn * PI / 180
        val dx = corner.right * width / 2
        val dy = corner.down * height / 2
        return x + dx * cos(angle) - dy * sin(angle) to y + dx * sin(angle) + dy * cos(angle)
    }
}

internal enum class Corner(val right: Int, val down: Int) {
    TopLeft(-1, -1),
    TopRight(1, -1),
    BottomRight(1, 1),
    BottomLeft(-1, 1),
    ;

    val opposite: Corner get() = entries[(ordinal + 2) % entries.size]
}

/**
 * Рамка вокруг всей карты, за которую её двигают. Единственную картинку обводит по её краям, даже повёрнутую,
 * остальное прямоугольником по сторонам света. `null`, если обводить нечего.
 */
internal fun frameOf(drawing: Drawing): Placement? {
    val onlyImage = drawing.images.singleOrNull()?.takeIf { drawing == Drawing(images = listOf(it)) }
    if (onlyImage != null) {
        val points = onlyImage.corners.map { Mercator.x(it.lon) to Mercator.y(it.lat) }
        val (topLeft, topRight, _, bottomLeft) = points
        val acrossX = topRight.first - topLeft.first
        val acrossY = topRight.second - topLeft.second
        return frame(
            x = points.map { it.first }.average(),
            y = points.map { it.second }.average(),
            width = hypot(acrossX, acrossY),
            height = hypot(bottomLeft.first - topLeft.first, bottomLeft.second - topLeft.second),
            turn = (atan2(acrossY, acrossX) * 180 / PI).mod(360.0),
        )
    }
    val bounds = drawing.bounds ?: return null
    val west = Mercator.x(bounds.west)
    val east = Mercator.x(bounds.east)
    val north = Mercator.y(bounds.north)
    val south = Mercator.y(bounds.south)
    return frame((west + east) / 2, (north + south) / 2, east - west, south - north, turn = 0.0)
}

private fun frame(x: Double, y: Double, width: Double, height: Double, turn: Double): Placement {
    val safeWidth = width.coerceAtLeast(MIN_FRAME)
    return Placement(x, y, safeWidth, aspect = safeWidth / height.coerceAtLeast(MIN_FRAME), turn)
}
