package app.meshmap.map

import android.content.res.Resources
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import app.meshmap.design.Palette
import app.meshmap.engine.Marker
import app.meshmap.engine.Place
import app.meshmap.engine.Vitals
import app.meshmap.geo.Drawing
import app.meshmap.geo.Viewport
import kotlin.math.pow
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.has
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOffset
import org.maplibre.android.style.layers.PropertyFactory.iconOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString

/** Бойцы, метки и следы слоями самой карты: так их могут быть сотни, и они не отстают от неё при движении. */
internal class SceneLayers(private val map: MapLibreMap, private val style: Style, resources: Resources, colors: Palette) {

    private val touchRadius = TOUCH_RADIUS_DP * resources.displayMetrics.density
    private val ground = GroundLayers(style, colors)

    /** Свои имена картинок у каждой темы: под прежним именем MapLibre и после смены стиля показывает старую. */
    private val theme = if (colors.night) "night" else "day"
    private val trails = source(TRAILS)
    private val rings = source(SELECTION)
    private val markers = source(MARKERS)
    private val units = source(UNITS)
    private val me = source(ME)
    private val groups = source(GROUPS)
    private val drawings = DrawingLayers(style, colors, below = TRAILS)

    /** Картинки, которые карта держит только пока они нужны: бойцы, подписи, группы, свои метки. */
    private val temporary = mutableSetOf<String>()
    private var images: MapImages? = null
    private var shown = MapScene()
    private var labels = emptyMap<Long, LabelPlace>()

    private val turns = Turns()
    private var myHeading: Double? = null

    init {
        // Бойцы сдвигаются каждую секунду, и на каждый сдвиг карта ещё треть секунды рисовала бы плавное появление значков.
        style.transition = style.transition.run { TransitionOptions(duration, delay, false) }
        style.addLayer(
            LineLayer(TRAILS, TRAILS).withProperties(
                lineColor(get(COLOR)),
                lineWidth(TRAIL_WIDTH),
                lineCap(Property.LINE_CAP_BUTT),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        style.addLayer(signs(SELECTION))
        LabelSide.entries.forEach { side -> style.addLayer(labels(side)) }
        style.addLayer(signs(MARKERS))
        style.addLayer(drops(UNITS))
        // Капли поворачиваются вместе с картой, а знаки состояния стоят ровно, поэтому слой у них свой.
        style.addLayer(signs(VITALS, UNITS).withFilter(has(VITALS)).withProperties(iconImage(get(VITALS))))
        style.addLayer(signs(GROUPS))
        // Я поверх всех: внутри одного слоя карта сама решает, кто выше. И поворачиваюсь я чаще остальных.
        style.addLayer(drops(ME).apply { iconOpacityTransition = TransitionOptions(0, 0) })
    }

    fun show(scene: MapScene, images: MapImages) {
        prepareImages(scene, images)
        ground.show(scene.background, scene.grid)
        if (scene.trails != shown.trails) showTrails(scene.trails)
        if (scene.selection != shown.selection) rings.setGeoJson(collection(listOfNotNull(scene.selection).map { feature(it, RING) }))
        if (scene.markers != shown.markers) markers.setGeoJson(collection(scene.markers.map { feature(it.place, it.icon.key) }))
        if (scene.groups != shown.groups) groups.setGeoJson(collection(scene.groups.map { feature(it.place, it.key) }))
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
    fun hideMe(hidden: Boolean) {
        style.getLayer(ME)?.setProperties(iconOpacity(if (hidden) 0f else 1f))
    }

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
    fun targetsAt(point: LatLng): List<MapTarget> {
        val finger = map.projection.toScreenLocation(point)
        val area = RectF(finger.x, finger.y, finger.x, finger.y).apply { inset(-touchRadius, -touchRadius) }
        val places = shown.units.map { MapTarget.Unit(it.id) to it.place } +
            shown.groups.map { MapTarget.Group(it.members) to it.place } +
            shown.markers.map { MapTarget.Marker(it.id) to it.place }
        return places
            .map { (target, place) -> target to map.projection.toScreenLocation(place.toLatLng()) }
            .filter { (_, screen) -> area.contains(screen.x, screen.y) }
            .sortedBy { (_, screen) -> (screen.x - finger.x).pow(2) + (screen.y - finger.y).pow(2) }
            .map { (target, _) -> target }
    }

    private fun prepareImages(scene: MapScene, images: MapImages) {
        val redraw = this.images != images
        if (redraw) {
            MapImages.MARKERS.forEach { addImage(it.name, images.marker(it)) }
            addImage(RING, images.ring())
        }
        val needed = buildMap<String, () -> ImageBitmap> {
            scene.units.forEach { put(it.key) { images.unit(it) } }
            scene.units.mapNotNull { it.badge }.forEach { put(it.key) { images.vitals(it) } }
            scene.units.mapNotNull { it.label }.forEach { put(it.key) { images.label(it) } }
            scene.groups.forEach { put(it.key) { images.group(it.members.size, it.worst) } }
            scene.markers.map { it.icon }.filterIsInstance<MarkerIcon.Own>().forEach { put(it.key) { images.own(it.picture) } }
        }
        (temporary - needed.keys).forEach { style.removeImage(named(it)) }
        temporary.retainAll(needed.keys)
        needed.filterKeys { temporary.add(it) || redraw }.forEach { (key, draw) -> addImage(key, draw()) }
    }

    private fun addImage(key: String, image: ImageBitmap) = style.addImage(named(key), image.asAndroidBitmap())

    private fun named(key: String) = "$theme/$key"

    private fun showUnits() = units.setGeoJson(collection(shown.units.filterNot { it.isMe }.map { unitFeature(it, turns[it.id]) }))

    private fun showMe() = me.setGeoJson(collection(shown.units.filter { it.isMe }.map { unitFeature(it, myHeading ?: it.heading) }))

    private fun showTrails(all: List<MapTrail>) {
        trails.setGeoJson(
            collection(
                all.map { trail ->
                    val lines = trail.segments.filter { it.size > 1 }.map { LineString.fromLngLats(it.map(Place::toPoint)) }
                    Feature.fromGeometry(MultiLineString.fromLineStrings(lines)).apply {
                        addStringProperty(COLOR, trail.color.toArgb().toRgba())
                    }
                },
            ),
        )
    }

    private fun unitFeature(unit: MapUnit, heading: Double?): Feature = feature(unit.place, unit.key).apply {
        addNumberProperty(HEADING, heading ?: 0.0)
        unit.badge?.let { addStringProperty(VITALS, named(it.key)) }
        unit.label?.let { addStringProperty(LABEL, named(it.key)) }
        labels[unit.id]?.let {
            addStringProperty(SIDE, it.side.name)
            addNumberProperty(GAP, it.gap)
        }
    }

    private fun source(id: String) = GeoJsonSource(id).also(style::addSource)

    private fun signs(id: String, source: String = id) = SymbolLayer(id, source).withProperties(
        iconImage(get(IMAGE)),
        iconAllowOverlap(true),
        iconIgnorePlacement(true),
    )

    private fun drops(id: String) = signs(id).withProperties(
        iconRotate(get(HEADING)),
        iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
    )

    private fun labels(side: LabelSide): SymbolLayer {
        val (anchor, x, y) = when (side) {
            LabelSide.Right -> Triple(Property.ICON_ANCHOR_LEFT, 1f, 0f)
            LabelSide.Left -> Triple(Property.ICON_ANCHOR_RIGHT, -1f, 0f)
            LabelSide.Below -> Triple(Property.ICON_ANCHOR_TOP, 0f, 1f)
            LabelSide.Above -> Triple(Property.ICON_ANCHOR_BOTTOM, 0f, -1f)
        }
        fun offset(gap: Float) = literal(arrayOf<Any>(x * gap, y * gap))
        fun gapIs(gap: Float) = eq(get(GAP), literal(gap))
        return SymbolLayer("$LABEL-${side.name}", UNITS).withFilter(eq(get(SIDE), literal(side.name))).withProperties(
            iconImage(get(LABEL)),
            iconAnchor(anchor),
            iconOffset(
                switchCase(
                    gapIs(MapScene.NOSE_GAP), offset(MapScene.NOSE_GAP),
                    gapIs(MapScene.RING_GAP), offset(MapScene.RING_GAP),
                    offset(MapScene.GAP),
                ),
            ),
            iconAllowOverlap(true),
            iconIgnorePlacement(true),
        )
    }

    private fun feature(place: Place, image: String) =
        Feature.fromGeometry(place.toPoint()).apply { addStringProperty(IMAGE, named(image)) }

    private fun Viewport.dpOf(place: Place) = toScreen(place).let { Offset((it.x / density).toFloat(), (it.y / density).toFloat()) }

    private val MapUnit.key
        get() = "unit/$isMe/$paint/${vitals.paint.takeIf { isMe && !vitals.isAlive }}/$old/${heading != null}"
    private val Vitals.key get() = "vitals/$sign/$paint"
    private val MapLabel.key get() = "label/${color.toArgb()}/$text"
    private val MapGroup.key get() = "group/${members.size}/${worst.key}"
    private val MarkerIcon.key
        get() = when (this) {
            is MarkerIcon.Common -> sign.name
            is MarkerIcon.Own -> if (picture == null) "own/none" else "own/$name"
        }

    private companion object {
        const val TRAILS = "trails"
        const val SELECTION = "selection"
        const val MARKERS = "markers"
        const val UNITS = "units"
        const val VITALS = "vitals"
        const val ME = "me"
        const val GROUPS = "groups"
        const val IMAGE = "image"
        const val LABEL = "label"
        const val SIDE = "side"
        const val GAP = "gap"
        const val HEADING = "heading"
        const val COLOR = "color"
        const val RING = "ring"

        const val TOUCH_RADIUS_DP = 32

        /** Больше бойцов поворачиваем сразу: каждый шаг плавного поворота заново отдаёт карте их всех. */
        const val MAX_SMOOTH = 40
    }
}
