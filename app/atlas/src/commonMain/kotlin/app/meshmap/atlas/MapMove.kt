package app.meshmap.atlas

import app.meshmap.engine.MapPlace
import app.meshmap.engine.Place
import app.meshmap.geo.Drawing
import app.meshmap.geo.Mercator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.serialization.Serializable

/**
 * Как игрок передвинул карту: одно преобразование на все её части, поэтому они не расходятся.
 *
 * Считается в плоскости [Mercator] от её начала: масштаб, поворот по часовой стрелке в градусах, потом сдвиг.
 */
@Serializable
public data class MapMove(val scale: Double, val turn: Double, val dx: Double, val dy: Double) {

    public fun point(x: Double, y: Double): Pair<Double, Double> {
        val angle = turn * PI / 180
        return scale * (x * cos(angle) - y * sin(angle)) + dx to scale * (x * sin(angle) + y * cos(angle)) + dy
    }

    /** Готовые плитки остаются на месте, см. [MyMap.canMove]. */
    public fun applyTo(drawing: Drawing): Drawing = drawing.copy(
        images = drawing.images.map { it.copy(corners = it.corners.map(::place)) },
        pins = drawing.pins.map { it.copy(place = place(it.place)) },
        strokes = drawing.strokes.map { it.copy(places = it.places.map(::place)) },
        areas = drawing.areas.map { it.copy(edge = it.edge.map(::place)) },
    )

    private fun place(old: Place): Place =
        point(Mercator.x(old.lon), Mercator.y(old.lat)).let { (x, y) -> Mercator.place(x, y) }

    internal fun toPlace() = MapPlace(scale, turn, dx, dy)
}

/** Положение приходит из сети. С негодным масштабом карта лежит как в файле. */
internal fun MapPlace.toMove(): MapMove? = MapMove(scale, turn, dx, dy).takeIf { scale > 0 }
