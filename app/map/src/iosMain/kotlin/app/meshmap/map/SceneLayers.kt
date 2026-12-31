package app.meshmap.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import app.meshmap.design.Palette
import app.meshmap.engine.Place
import app.meshmap.geo.Drawing
import app.meshmap.geo.ScreenPoint
import app.meshmap.geo.Viewport
import kotlin.math.abs
import kotlin.math.hypot

/** Бойцы, метки и следы слоями самой карты: так их могут быть сотни, и они не отстают от неё при движении. */
internal class SceneLayers(private val board: MapBoard, style: SceneStyle, colors: Palette) {

    /** Свои имена картинок у каждой темы, как на Android: под прежним именем там и после смены стиля видна старая. */
    private val theme = if (colors.night) "night" else "day"
    private val ground = GroundLayers(board, style.mapLayers)
    private val drawings = DrawingLayers(board, colors, below = Layers.TRAILS, isCurrent = { !retired })

    /** На карте уже другой стиль. */
    private var retired = false

    /** Картинки, которые карта держит только пока они нужны: бойцы, подписи, группы, свои метки. */
    private val temporary = mutableSetOf<String>()
    private var images: MapImages? = null
    private var shown = MapScene()
    private var labels = emptyMap<Long, LabelPlace>()

    private val turns = Turns()
    private var myHeading: Double? = null

    fun retire() {
        retired = true
    }

    /** [density]: с какой плотностью нарисованы [images]. */
    fun show(scene: MapScene, images: MapImages, density: Float) {
        prepareImages(scene, images, density)
        ground.show(scene.background, scene.grid)
        if (scene.trails != shown.trails) showTrails(scene.trails)
        if (scene.selection != shown.selection) set(Layers.SELECTION, listOfNotNull(scene.selection).map { sign(it, RING) })
        if (scene.markers != shown.markers) set(Layers.MARKERS, scene.markers.map { sign(it.place, it.icon.key) })
        if (scene.groups != shown.groups) set(Layers.GROUPS, scene.groups.map { sign(it.place, it.key) })
        val (mine, others) = scene.units.partition { it.isMe }
        val iMoved = mine != shown.units.filter { it.isMe }
        val othersMoved = others != shown.units.filterNot { it.isMe }
        this.images = images
        shown = scene
        if (iMoved) showMe()
        if (othersMoved) {
            if (others.size > MAX_SMOOTH) turns.jump(others.headings()) else turns.aim(others.headings())
            showUnits()
        }
    }

    /** Доводит бойцов до направлений, которые пришли с последними сообщениями. */
    suspend fun turnOthers() = turns.run(::showUnits)

    /** Где меня рисовать, решает экран: пока карта едет за мной, я стою поверх неё, и здесь меня не видно. */
    fun hideMe(hidden: Boolean) = board.setOpacity(Layers.ME, if (hidden) 0.0 else 1.0)

    /** [degrees]: куда я смотрю сейчас. Приходит само, а не вместе со сценой. */
    fun turnMe(degrees: Double?) {
        myHeading = degrees
        showMe()
    }

    private fun List<MapUnit>.headings() = mapNotNull { unit -> unit.heading?.let { unit.id to it } }.toMap()

    fun fadeDrawings(opacities: Map<Drawing, Float>) = drawings.fade(opacities)

    suspend fun showDrawings(all: List<Drawing>) = drawings.show(all)

    fun placeLabels(view: Viewport) {
        val images = images ?: return
        val groups = shown.groups.map { LabelledSign(view.dpOf(it.place), label = null) }
        val markers = shown.markers.map { LabelledSign(view.dpOf(it.place), label = null) }
        val units = shown.units.map { unit ->
            LabelledSign(view.dpOf(unit.place), unit.label?.let(images::labelSize)) { shown.labelGap(unit, it, view.bearing) }
        }
        val found = placeLabels(units + groups + markers)
        val next = shown.units.zip(found).mapNotNull { (unit, label) -> label?.let { unit.id to it } }.toMap()
        if (next != labels) {
            labels = next
            showUnits()
        }
    }

    /** Всё под пальцем, ближайшее первым. */
    fun targetsAt(finger: ScreenPoint, view: Viewport): List<MapTarget> {
        val radius = TOUCH_RADIUS_DP * view.density
        val places = shown.units.map { MapTarget.Unit(it.id) to it.place } +
            shown.groups.map { MapTarget.Group(it.members) to it.place } +
            shown.markers.map { MapTarget.Marker(it.id) to it.place }
        return places
            .map { (target, place) -> target to view.toScreen(place) }
            .filter { (_, at) -> abs(at.x - finger.x) < radius && abs(at.y - finger.y) < radius }
            .sortedBy { (_, at) -> hypot(at.x - finger.x, at.y - finger.y) }
            .map { (target, _) -> target }
    }

    private fun prepareImages(scene: MapScene, images: MapImages, density: Float) {
        fun add(key: String, image: ImageBitmap) {
            image.toUIImage(density)?.let { board.setImage(named(key), it) }
        }
        val redraw = this.images != images
        if (redraw) {
            MapImages.MARKERS.forEach { add(it.name, images.marker(it)) }
            add(RING, images.ring())
        }
        val needed = buildMap<String, () -> ImageBitmap> {
            scene.units.forEach { put(it.key) { images.unit(it) } }
            scene.units.mapNotNull { it.badge }.forEach { put(it.key) { images.vitals(it) } }
            scene.units.mapNotNull { it.label }.forEach { put(it.key) { images.label(it) } }
            scene.groups.forEach { put(it.key) { images.group(it.members.size, it.worst) } }
            scene.markers.map { it.icon }.filterIsInstance<MarkerIcon.Own>().forEach { put(it.key) { images.own(it.picture) } }
        }
        (temporary - needed.keys).forEach { board.removeImage(named(it)) }
        temporary.retainAll(needed.keys)
        needed.filterKeys { temporary.add(it) || redraw }.forEach { (key, draw) -> add(key, draw()) }
    }

    private fun named(key: String) = "$theme/$key"

    private fun set(source: String, shapes: List<Shape>) = board.setGeoJson(source, collection(shapes))

    private fun showUnits() = set(Layers.UNITS, shown.units.filterNot { it.isMe }.map { drop(it, turns[it.id]) })

    private fun showMe() = set(Layers.ME, shown.units.filter { it.isMe }.map { drop(it, myHeading ?: it.heading) })

    private fun showTrails(all: List<MapTrail>) = set(
        Layers.TRAILS,
        all.mapNotNull { trail ->
            val lines = trail.segments.filter { it.size > 1 }.ifEmpty { return@mapNotNull null }
            linesShape(lines, Facts.COLOR to trail.color.toArgb().toRgba())
        },
    )

    private fun drop(unit: MapUnit, heading: Double?): Shape {
        val label = labels[unit.id]
        return pointShape(
            unit.place,
            Facts.IMAGE to named(unit.key),
            Facts.HEADING to (heading ?: 0.0),
            Facts.VITALS to unit.badge?.let { named(it.key) },
            Facts.LABEL to unit.label?.let { named(it.key) },
            Facts.SIDE to label?.side?.name,
            Facts.GAP to label?.gap,
        )
    }

    private fun sign(place: Place, image: String) = pointShape(place, Facts.IMAGE to named(image))

    private fun Viewport.dpOf(place: Place) = toScreen(place).let { Offset((it.x / density).toFloat(), (it.y / density).toFloat()) }

    private companion object {
        const val RING = "ring"

        const val TOUCH_RADIUS_DP = 32

        /** Больше бойцов поворачиваем сразу: каждый шаг плавного поворота заново отдаёт карте их всех. */
        const val MAX_SMOOTH = 40
    }
}
