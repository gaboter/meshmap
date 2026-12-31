package app.meshmap.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.meshmap.design.MeshmapTheme
import app.meshmap.engine.Place
import app.meshmap.files.loadPicture
import app.meshmap.geo.Bounds
import app.meshmap.geo.ScreenPoint
import app.meshmap.geo.Viewport
import kotlin.math.atan2

/** Карта без дорог, но со всем, что лежит поверх неё: только для отладки экранов на компьютере. */
@Composable
public actual fun MapSurface(
    scene: MapScene,
    camera: MapCamera,
    self: MapSelf?,
    onTap: (List<MapTarget>) -> Unit,
    onLongPress: (Place, Offset) -> Unit,
    modifier: Modifier,
) {
    val images = rememberMapImages()
    val colors = MeshmapTheme.colors
    val density = LocalDensity.current
    val shown by rememberUpdatedState(scene)
    val pictures = remember(scene.drawings) {
        scene.drawings.flatMap { it.images }.associateWith { loadPicture(it.file, MAX_SIDE) }
    }
    Canvas(
        modifier.clipToBounds().background(if (colors.night) Color(0xFF2C312F) else Color(0xFFFDFCF6))
            .onSizeChanged { size ->
                val center = self?.place ?: camera.view?.center ?: scene.units.firstOrNull()?.place ?: Place(0.0, 0.0)
                val old = camera.view
                val scale = density.density.toDouble()
                camera.view = old?.copy(width = size.width, height = size.height)
                    ?: Viewport(center, MapCamera.START_ZOOM + 0.6, 0.0, size.width, size.height, scale)
                camera.actions = CanvasActions(camera)
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { at -> camera.view?.let { onLongPress(it.toPlace(ScreenPoint(at.x.toDouble(), at.y.toDouble())), at) } },
                    onTap = { at -> onTap(camera.view?.let { shown.targetsAt(at, it) }.orEmpty()) },
                )
            },
    ) {
        val view = camera.view ?: return@Canvas
        fun Place.onScreen() = view.toScreen(this).let { Offset(it.x.toFloat(), it.y.toFloat()) }
        fun path(places: List<Place>) = Path().apply {
            places.map { it.onScreen() }.forEachIndexed { index, at -> if (index == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) }
        }
        scene.grid?.let { grid ->
            grid.tiles.forEach { tile ->
                val topLeft = Place(tile.bounds.north, tile.bounds.west).onScreen()
                val bottomRight = Place(tile.bounds.south, tile.bounds.east).onScreen()
                drawRect(colors.outside, topLeft, Size(bottomRight.x - topLeft.x, bottomRight.y - topLeft.y))
            }
            grid.lines.forEach { (from, to) -> drawLine(colors.textMuted, from.onScreen(), to.onScreen(), 1.dp.toPx(), alpha = 0.35f) }
        }
        scene.drawings.forEach { drawing ->
            val alpha = scene.opacities[drawing] ?: 1f
            drawing.images.forEach { image -> pictures[image]?.let { drawGround(it, image.corners.map { place -> place.onScreen() }, alpha) } }
            drawing.areas.forEach { drawPath(path(it.edge), Color(it.fill.toInt()), alpha) }
            drawing.strokes.forEach { drawPath(path(it.places), Color(it.color.toInt()), alpha, Stroke(it.width.dp.toPx())) }
        }
        scene.trails.forEach { trail ->
            trail.segments.forEach { drawPath(path(it), trail.color, style = Stroke(TRAIL_WIDTH.dp.toPx(), join = StrokeJoin.Round)) }
        }
        scene.selection?.let { drawCentered(images.ring(), it.onScreen()) }
        val labels = placeLabels(
            scene.units.map { unit ->
                LabelledSign(unit.place.onScreen() / density.density, unit.label?.let(images::labelSize)) { scene.labelGap(unit, it, view.bearing) }
            },
        )
        fun drawDrop(unit: MapUnit) = unit.place.onScreen().let { at ->
            rotate(((unit.heading ?: 0.0) - view.bearing).toFloat(), at) { drawCentered(images.unit(unit), at) }
        }
        scene.units.forEachIndexed { index, unit ->
            labels[index]?.let { drawLabel(images.label(checkNotNull(unit.label)), unit.place.onScreen(), it) }
        }
        scene.markers.forEach { marker ->
            val image = when (val icon = marker.icon) {
                is MarkerIcon.Common -> images.marker(icon.sign)
                is MarkerIcon.Own -> images.own(icon.picture)
            }
            drawCentered(image, marker.place.onScreen())
        }
        // Порядок тот же, что у слоёв настоящей карты: я поверх всех.
        val (me, others) = scene.units.partition { it.isMe }
        others.forEach(::drawDrop)
        others.forEach { unit -> unit.badge?.let { drawCentered(images.vitals(it), unit.place.onScreen()) } }
        scene.groups.forEach { drawCentered(images.group(it.members.size, it.worst), it.place.onScreen()) }
        me.forEach(::drawDrop)
    }
}

private const val MAX_SIDE = 2048
private const val TOUCH_RADIUS_DP = 32

/** Бойцы и метки под пальцем, ближайшие первыми. */
private fun MapScene.targetsAt(finger: Offset, view: Viewport): List<MapTarget> {
    fun Place.distance() = view.toScreen(this).let { (Offset(it.x.toFloat(), it.y.toFloat()) - finger).getDistance() }
    val places = units.map { MapTarget.Unit(it.id) to it.place } + markers.map { MapTarget.Marker(it.id) to it.place }
    return places.filter { (_, place) -> place.distance() < TOUCH_RADIUS_DP * view.density }
        .sortedBy { (_, place) -> place.distance() }.map { (target, _) -> target }
}

private class CanvasActions(private val camera: MapCamera) : MapCamera.Actions {
    override fun zoomBy(step: Double) = change { it.copy(zoom = it.zoom + step) }
    override fun turnNorth() = change { it.copy(bearing = 0.0) }
    override fun show(place: Place) = pan(place)
    override fun pan(place: Place) = change { it.copy(center = place) }
    override fun fit(bounds: Bounds) = change {
        it.copy(center = bounds.center, zoom = Viewport.zoomToFit(bounds, it.width, it.height, it.density, 48 * it.density))
    }

    private fun change(next: (Viewport) -> Viewport) {
        camera.view = camera.view?.let(next)
    }
}

private fun DrawScope.drawLabel(image: ImageBitmap, at: Offset, label: LabelPlace) {
    val gap = label.gap * density
    val middle = Offset(at.x - image.width / 2f, at.y - image.height / 2f)
    drawImage(
        image,
        when (label.side) {
            LabelSide.Right -> Offset(at.x + gap, middle.y)
            LabelSide.Left -> Offset(at.x - gap - image.width, middle.y)
            LabelSide.Below -> Offset(middle.x, at.y + gap)
            LabelSide.Above -> Offset(middle.x, at.y - gap - image.height)
        },
    )
}

/** Картинка повёрнута вместе со своими углами. */
private fun DrawScope.drawGround(image: ImageBitmap, corners: List<Offset>, alpha: Float) {
    val (topLeft, topRight, _, bottomLeft) = corners
    val across = topRight - topLeft
    val down = bottomLeft - topLeft
    withTransform({
        translate(topLeft.x, topLeft.y)
        rotate(Math.toDegrees(atan2(across.y, across.x).toDouble()).toFloat(), Offset.Zero)
        scale(across.getDistance() / image.width, down.getDistance() / image.height, Offset.Zero)
    }) { drawImage(image, alpha = alpha) }
}

private fun DrawScope.drawCentered(image: ImageBitmap, at: Offset) =
    drawImage(image, at - Offset(image.width / 2f, image.height / 2f))

@Composable
public actual fun KeepMap(camera: MapCamera, content: @Composable () -> Unit): Unit = content()
