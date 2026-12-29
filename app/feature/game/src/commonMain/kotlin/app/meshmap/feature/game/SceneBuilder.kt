package app.meshmap.feature.game

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import app.meshmap.design.Palette
import app.meshmap.design.Sign
import app.meshmap.design.distanceTo
import app.meshmap.design.of
import app.meshmap.engine.Game
import app.meshmap.engine.Marker
import app.meshmap.engine.Paint
import app.meshmap.engine.Place
import app.meshmap.engine.Player
import app.meshmap.engine.TrailPiece
import app.meshmap.engine.Vitals
import app.meshmap.geo.Viewport
import app.meshmap.map.MapGroup
import app.meshmap.map.MapLabel
import app.meshmap.map.MapMarker
import app.meshmap.map.MapScene
import app.meshmap.map.MapTrail
import app.meshmap.map.MapUnit
import app.meshmap.map.MarkerIcon

/** Старше этого капля становится пустой: место могло измениться. */
internal const val FRESH_MS = 60_000L

/** Бойцы ближе этого друг к другу на экране сливаются в один круг, точек. */
private const val GROUP_DISTANCE = 24.0

private typealias Seen = Pair<Player, Place>

/** Кто важнее, тот раньше получает место для подписи. */
private val LABEL_PRIORITY = compareBy<Seen> { (player, _) -> player.vitals.isAlive }

/** [gaze]: куда я смотрю. [selected]: боец, чьё окно открыто. Он всегда виден отдельно. */
internal fun buildScene(state: GameState, gaze: Double?, view: Viewport?, selected: Long?, selection: Place?, now: Long, colors: Palette): MapScene {
    val game = state.game ?: return MapScene()
    val from = state.self?.place
    val others = game.others
        .mapNotNull { player -> player.place?.let { player to it } }
        .sortedWith(LABEL_PRIORITY.thenBy { (_, place) -> from?.distanceTo(place) ?: 0.0 })
    val (crowded, single) = groupNearby(others, view, selected).partition { it.size > 1 }
    return MapScene(
        background = state.settings.background,
        drawings = state.maps.map { it.drawing },
        opacities = state.maps.associate { it.drawing to it.opacity },
        units = single.map { (seen) -> unit(seen, now, state.settings.showCallsigns, colors) } + listOfNotNull(selfUnit(state, gaze, game)),
        groups = crowded.map(::group),
        markers = game.markers
            .filter { state.settings.showOthersMarkers || it.author == game.me }
            .map { MapMarker(it.id, it.icon(state.pictures), it.place) },
        trails = game.people.flatMap { player ->
            if (player.id == game.me) {
                player.trails(state.self?.takeIf { it.live }?.place, colors.self, colors)
            } else {
                player.trails(player.place, player.color, colors)
            }
        },
        selection = selection,
    )
}

/** Каждый боец попадает в круг к первому, кто оказался рядом. */
internal fun groupNearby(all: List<Seen>, view: Viewport?, selected: Long?): List<List<Seen>> {
    if (view == null) return all.map(::listOf)
    val reach = GROUP_DISTANCE * view.density * view.metersPerPixel
    val groups = mutableListOf<MutableList<Seen>>()
    for (seen in all) {
        val (player, place) = seen
        val near = groups.takeIf { player.id != selected }
            ?.find { (first) -> first.first.id != selected && first.second.distanceTo(place) < reach }
        if (near != null) near += seen else groups += mutableListOf(seen)
    }
    return groups
}

private fun group(members: List<Seen>) = MapGroup(
    members = members.map { (player, _) -> player.id },
    place = Place(members.map { it.second.lat }.average(), members.map { it.second.lon }.average()),
    worst = members.map { (player, _) -> player.vitals }.maxBy(::severity),
)

/** Мёртвый важнее раненого, раненый важнее остальных. */
private fun severity(vitals: Vitals) = when (vitals.id) {
    Vitals.DEAD -> 3
    Vitals.WOUNDED -> 2
    Vitals.ALIVE -> 0
    else -> 1
}

private fun unit(seen: Seen, now: Long, withLabel: Boolean, colors: Palette): MapUnit {
    val (player, place) = seen
    return MapUnit(
        id = player.id,
        place = place,
        heading = player.heading,
        label = player.callsign?.takeIf { withLabel && it.isNotBlank() }?.let { MapLabel(it, colors.label(player.vitals)) },
        paint = player.color,
        vitals = player.vitals,
        old = player.isOld(now),
    )
}

/** О бойце давно ничего не слышно: место могло измениться. */
internal fun Player.isOld(now: Long): Boolean = now - (placeAt ?: 0) >= FRESH_MS

/** Позывной выделяется, только когда нужна помощь: на своих цветах его было бы не прочитать. */
private fun Palette.label(vitals: Vitals): Color =
    if (vitals.id == Vitals.WOUNDED || vitals.id == Vitals.DEAD) of(vitals.paint) else text

private fun selfUnit(state: GameState, gaze: Double?, game: Game): MapUnit? = state.self?.let { self ->
    MapUnit(
        id = game.me,
        place = self.place,
        heading = gaze,
        vitals = game.self?.vitals ?: Vitals.Alive,
        old = !self.live,
        isMe = true,
    )
}

private fun Marker.icon(pictures: Map<String, ImageBitmap>): MarkerIcon =
    kind?.let { MarkerIcon.Common(Sign.of(it)) } ?: MarkerIcon.Own(picture ?: id, pictures[picture])

/** Каждый шаг остаётся цвета состояния, в котором боец был, когда его сделал. Конец следа всегда доходит до знака, [end]. */
private fun Player.trails(end: Place?, alive: Paint, colors: Palette): List<MapTrail> {
    val last = trail.lastOrNull()?.points?.lastOrNull()
    val live = if (last != null && end != null) listOf(TrailPiece(vitals.id, vitals.paint.takeUnless { vitals.isAlive }, listOf(last, end))) else emptyList()
    return (trail + live).filter { it.points.size > 1 }
        .groupBy({ it.paint ?: alive }, { it.points })
        .map { (paint, pieces) -> MapTrail(colors.of(paint), pieces) }
}
