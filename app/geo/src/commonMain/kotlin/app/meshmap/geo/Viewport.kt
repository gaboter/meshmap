package app.meshmap.geo

import app.meshmap.engine.Place
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sin

/** Точка экрана, пиксели от левого верхнего угла. */
public data class ScreenPoint(val x: Double, val y: Double)

/**
 * Какую часть земли показывает экран. Переводит место в точку экрана и обратно.
 *
 * [density]: пикселей в одной точке экрана. [bearing]: куда смотрит верх экрана, градусы от севера.
 */
public data class Viewport(
    val center: Place,
    val zoom: Double,
    val bearing: Double,
    val width: Int,
    val height: Int,
    val density: Double,
) {
    /** Сколько пикселей занял бы весь мир при этом масштабе. */
    public val worldSize: Double = TILE_SIZE * density * 2.0.pow(zoom)
    private val turn = bearing * PI / 180

    public val metersPerPixel: Double get() = EQUATOR_M * cos(center.lat * PI / 180) / worldSize

    public fun toScreen(place: Place): ScreenPoint {
        val east = (Mercator.x(place.lon) - Mercator.x(center.lon)) * worldSize
        val south = (Mercator.y(place.lat) - Mercator.y(center.lat)) * worldSize
        return ScreenPoint(
            x = width / 2.0 + east * cos(turn) + south * sin(turn),
            y = height / 2.0 - east * sin(turn) + south * cos(turn),
        )
    }

    public fun toPlace(point: ScreenPoint): Place {
        val dx = point.x - width / 2.0
        val dy = point.y - height / 2.0
        val east = dx * cos(turn) - dy * sin(turn)
        val south = dx * sin(turn) + dy * cos(turn)
        return Mercator.place(Mercator.x(center.lon) + east / worldSize, Mercator.y(center.lat) + south / worldSize)
    }

    /**
     * Экран уже стоит так, как просят: разницы не заметить.
     * Место по спутникам дрожит, даже когда человек стоит, и двигать за ним карту каждую секунду незачем.
     */
    public fun isAt(place: Place, zoom: Double, bearing: Double): Boolean =
        isNear(place) && abs(zoom - this.zoom) < STILL_ZOOM && turnBetween(bearing, this.bearing) < STILL_TURN

    /** Место в середине экрана. */
    public fun isNear(place: Place): Boolean {
        val at = toScreen(place)
        return hypot(at.x - width / 2.0, at.y - height / 2.0) < STILL_SHIFT * density
    }

    /** Что видно на экране. У повёрнутой карты это прямоугольник вокруг экрана. */
    public val bounds: Bounds
        get() = boundsOf(0.0, 0.0, width.toDouble(), height.toDouble())

    public fun boundsOf(left: Double, top: Double, right: Double, bottom: Double): Bounds = checkNotNull(
        Bounds.of(listOf(left to top, right to top, right to bottom, left to bottom).map { (x, y) -> toPlace(ScreenPoint(x, y)) }),
    )

    public companion object {
        private const val TILE_SIZE = 512.0
        private const val EQUATOR_M = 40_075_016.686

        /** Точек экрана. */
        private const val STILL_SHIFT = 4.0
        private const val STILL_ZOOM = 0.01

        /** Градусов. */
        private const val STILL_TURN = 0.5

        /** Масштаб, при котором [bounds] целиком помещаются на экран с полями [padding] пикселей. */
        public fun zoomToFit(bounds: Bounds, width: Int, height: Int, density: Double, padding: Double): Double {
            val spanX = (Mercator.x(bounds.east) - Mercator.x(bounds.west)).coerceAtLeast(MIN_SPAN)
            val spanY = (Mercator.y(bounds.south) - Mercator.y(bounds.north)).coerceAtLeast(MIN_SPAN)
            val perWidth = (width - padding * 2).coerceAtLeast(1.0) / spanX
            val perHeight = (height - padding * 2).coerceAtLeast(1.0) / spanY
            return log2(minOf(perWidth, perHeight) / (TILE_SIZE * density))
        }

        private const val MIN_SPAN = 1e-9
    }
}
