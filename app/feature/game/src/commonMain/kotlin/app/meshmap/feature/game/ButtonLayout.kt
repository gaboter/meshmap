package app.meshmap.feature.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import app.meshmap.preferences.Spot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Где стоят кнопки карты. Все размеры в точках экрана без учёта размера интерфейса: главные кнопки от него не растут.
 */

/** Кнопка или плашка карты. */
internal sealed interface MapControl {
    /** Под этим именем хранится место. */
    val key: String

    data object Plate : MapControl { override val key = "plate" }
    data object Follow : MapControl { override val key = "follow" }
    data object Settings : MapControl { override val key = "settings" }
    data object North : MapControl { override val key = "north" }
    data object ZoomIn : MapControl { override val key = "zoom_in" }
    data object ZoomOut : MapControl { override val key = "zoom_out" }

    /** Кнопка состояния с этим номером. */
    data class State(val id: Int) : MapControl { override val key get() = STATE + id }

    companion object {
        private const val STATE = "state_"
        fun isState(key: String) = key.startsWith(STATE)
    }
}

internal val MapControl.isRound get() = this == MapControl.North || this == MapControl.ZoomIn || this == MapControl.ZoomOut

/** Кнопка на своём обычном месте. */
internal class Placed(val control: MapControl, val usual: Rect)

/** Что сейчас есть на карте и какого оно размера. */
internal data class ControlSet(
    /** Номера кнопок состояния по порядку. */
    val states: List<Int>,
    val zoom: Boolean,
    /** Плашка связи, пока она свёрнута. */
    val plate: Size,
    /** Во сколько раз увеличен интерфейс. */
    val scale: Float,
)

/** Обычные места. [area]: экран без выреза камеры. Место кнопки севера занято, даже пока её не видно: иначе с её появлением сдвинулись бы другие. */
internal fun usualPlaces(set: ControlSet, area: Rect, landscape: Boolean): List<Placed> = buildList {
    val top = area.top + if (landscape) GAP else TOP_MARGIN
    val left = area.left + GAP
    val right = area.right - GAP
    val main = Size(MAIN, MAIN)
    val round = Size(ROUND, ROUND) * set.scale
    fun put(control: MapControl, x: Float, y: Float, size: Size) = add(Placed(control, Rect(Offset(x, y), size)))

    put(MapControl.Plate, left, top, set.plate)
    if (landscape) {
        val bottom = area.bottom - GAP
        put(MapControl.Follow, right - MAIN, top, main)
        slots(bottom - top).take(set.states.size).forEachIndexed { index, (along, row) ->
            put(MapControl.State(set.states[index]), right - MAIN - row * STEP, bottom - MAIN - along * STEP, main)
        }
        val settings = main * set.scale
        put(MapControl.Settings, left, bottom - settings.height, settings)
        val y = area.bottom - ZOOM_BOTTOM - round.height
        val zoomIn = area.center.x + ZOOM_GAP / 2
        if (set.zoom) {
            put(MapControl.ZoomOut, area.center.x - ZOOM_GAP / 2 - round.width, y, round)
            put(MapControl.ZoomIn, zoomIn, y, round)
        }
        put(MapControl.North, zoomIn + round.width + ZOOM_GAP, y, round)
    } else {
        val bottom = area.bottom - BOTTOM_MARGIN
        put(MapControl.Follow, right - MAIN, bottom - MAIN, main)
        slots(right - left).take(set.states.size).forEachIndexed { index, (along, row) ->
            put(MapControl.State(set.states[index]), left + along * STEP, bottom - MAIN - row * STEP, main)
        }
        val settings = Size(SETTINGS, SETTINGS) * set.scale
        put(MapControl.Settings, right - settings.width, top, settings)
        val x = right - round.width
        val zoomOut = (area.top + bottom) / 2 + ZOOM_GAP / 2
        if (set.zoom) {
            put(MapControl.ZoomIn, x, zoomOut - ZOOM_GAP - round.height, round)
            put(MapControl.ZoomOut, x, zoomOut, round)
        }
        put(MapControl.North, x, zoomOut + round.height + ZOOM_GAP, round)
    }
}

/** Места кнопок состояния: номер в ряду и номер ряда. В первом ряду последнее место занято «Где я». */
private fun slots(length: Float): Sequence<Pair<Int, Int>> {
    val inRow = max(((length + GAP) / STEP).toInt(), 2)
    return generateSequence(0) { it + 1 }.flatMap { row -> (0..<if (row == 0) inRow - 1 else inRow).map { it to row } }
}

/**
 * Расставляет кнопки: сначала те, что игрок передвинул сам, потом остальные на обычные места.
 * Кому место не досталось, встаёт на ближайшее свободное.
 */
internal fun arrange(controls: List<Placed>, moved: Map<String, Spot>, area: Rect): Map<MapControl, Rect> {
    val (own, usual) = controls.partition { it.control.key in moved }
    val result = LinkedHashMap<MapControl, Rect>()
    for (item in own + usual) {
        val wanted = moved[item.control.key]?.place(item.usual.size, area) ?: item.usual
        result[item.control] = nearestFree(wanted.inside(area), result.values, area)
    }
    return result
}

internal fun Rect.toSpot(area: Rect): Spot {
    val fromRight = center.x > area.center.x
    val fromBottom = center.y > area.center.y
    return Spot(
        x = if (fromRight) area.right - right else left - area.left,
        y = if (fromBottom) area.bottom - bottom else top - area.top,
        fromRight, fromBottom,
    )
}

private fun Spot.place(size: Size, area: Rect) = Rect(
    Offset(
        if (fromRight) area.right - x - size.width else area.left + x,
        if (fromBottom) area.bottom - y - size.height else area.top + y,
    ),
    size,
)

/** Сдвигает на экран то, что вышло за край. */
internal fun Rect.inside(area: Rect): Rect = translate(
    Offset(
        max(area.left - left, min(0f, area.right - right)),
        max(area.top - top, min(0f, area.bottom - bottom)),
    ),
)

/** Ближайшее к [wanted] место, где ни на кого не наезжаешь. Если свободного нет, остаётся на своём. */
internal fun nearestFree(wanted: Rect, taken: Collection<Rect>, area: Rect): Rect {
    if (taken.none(wanted::overlaps)) return wanted
    val xs = taken.flatMap { listOf(it.left - GAP - wanted.width, it.right + GAP, it.left, it.right - wanted.width) } + wanted.left
    val ys = taken.flatMap { listOf(it.top - GAP - wanted.height, it.bottom + GAP, it.top, it.bottom - wanted.height) } + wanted.top
    return xs.flatMap { x -> ys.map { y -> Rect(Offset(x, y), wanted.size).inside(area) } }
        .filter { place -> taken.none { it.inflate(GAP - EPSILON).overlaps(place) } }
        .minByOrNull { (it.topLeft - wanted.topLeft).getDistanceSquared() } ?: wanted
}

/** Где раскрывается плашка связи: [up] вверх или вниз, [toLeft] влево или вправо. Угол со счётчиками остаётся на месте. */
internal class PlateRoom(val place: Rect, val up: Boolean, val toLeft: Boolean)

/** Плашка растёт туда, где до края экрана дальше, и останавливается перед [buttons]. */
internal fun plateRoom(plate: Rect, buttons: Collection<Rect>, area: Rect): PlateRoom {
    val up = plate.center.y > area.center.y
    val toLeft = plate.center.x > area.center.x
    val whole = Rect(
        left = if (toLeft) area.left + GAP else plate.left,
        top = if (up) area.top + GAP else plate.top,
        right = if (toLeft) plate.right else area.right - GAP,
        bottom = if (up) plate.bottom else area.bottom - GAP,
    )
    val place = buttons.fold(whole) { room, button ->
        if (!room.overlaps(button)) return@fold room
        val narrower = if (toLeft) room.copy(left = button.right + GAP) else room.copy(right = button.left - GAP)
        val shorter = if (up) room.copy(top = button.bottom + GAP) else room.copy(bottom = button.top - GAP)
        // Если кнопки стоят вплотную, список ложится поверх них: иначе его не прочитать.
        listOf(narrower, shorter).filter { it.width >= LEAST_ROOM && it.height >= LEAST_ROOM }.maxByOrNull { it.width * it.height } ?: room
    }
    return PlateRoom(place, up, toLeft)
}

/** Взятая кнопка и просвет между ней и той, к которой она притянулась. */
internal class Pulled(val place: Rect, val magnet: Rect?)

/** Рядом с соседней кнопкой взятая встаёт на расстоянии [GAP] и равняется по её краю. */
internal fun pull(free: Rect, others: Collection<Rect>, area: Rect): Pulled {
    val pulled = others.mapNotNull { free.pulledTo(it) }
        .filter { (place, _) -> place == place.inside(area) && others.none(place::overlaps) }
        .minByOrNull { (place, _) -> (place.topLeft - free.topLeft).getDistanceSquared() }
    return pulled?.let { (place, magnet) -> Pulled(place, magnet) } ?: Pulled(free, magnet = null)
}

private fun Rect.pulledTo(other: Rect): Pair<Rect, Rect>? {
    val beside = top < other.bottom && bottom > other.top
    val above = left < other.right && right > other.left
    return when {
        beside -> {
            val toRight = center.x > other.center.x
            val x = if (toRight) other.right + GAP else other.left - GAP - width
            if (abs(x - left) > PULL) return null
            val place = Rect(Offset(x, aligned(top, bottom, other.top, other.bottom)), size)
            val gap = if (toRight) other.right else other.left - GAP
            place to Rect(gap, max(place.top, other.top), gap + GAP, min(place.bottom, other.bottom))
        }
        above -> {
            val toBottom = center.y > other.center.y
            val y = if (toBottom) other.bottom + GAP else other.top - GAP - height
            if (abs(y - top) > PULL) return null
            val place = Rect(Offset(aligned(left, right, other.left, other.right), y), size)
            val gap = if (toBottom) other.bottom else other.top - GAP
            place to Rect(max(place.left, other.left), gap, min(place.right, other.right), gap + GAP)
        }
        else -> null
    }
}

/** Начало отрезка, выровненного по ближайшему краю соседа, если тот недалеко. */
private fun aligned(start: Float, end: Float, otherStart: Float, otherEnd: Float): Float =
    listOf(otherStart, otherEnd - (end - start)).minBy { abs(it - start) }.takeIf { abs(it - start) <= PULL } ?: start

/** Просвет между кнопками и отступ от края экрана. */
internal const val GAP = 8f
private const val MAIN = 80f
private const val STEP = MAIN + GAP
private const val SETTINGS = 64f
private const val ROUND = 48f

/** Просвет внутри группы «+», «−» и север. */
private const val ZOOM_GAP = 12f

/** В горизонтальном виде под группой подпись карты. */
private const val ZOOM_BOTTOM = 16f

private const val TOP_MARGIN = 12f

/** Под кнопками остаётся место для подписи карты. */
private const val BOTTOM_MARGIN = 20f

/** В меньшее место список бойцов не поместится. */
private const val LEAST_ROOM = 200f

/** Ближе этого кнопка притягивается. */
private const val PULL = 12f
private const val EPSILON = 0.01f
