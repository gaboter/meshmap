package app.meshmap.map

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Viewport
import app.meshmap.geo.turnBetween
import kotlin.math.max
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMap.CancelableCallback
import org.maplibre.android.maps.MapLibreMap.OnCameraIdleListener
import org.maplibre.android.maps.MapLibreMap.OnCameraMoveListener
import org.maplibre.android.maps.MapLibreMap.OnMoveListener
import org.maplibre.android.maps.MapLibreMap.OnRotateListener
import org.maplibre.android.maps.MapLibreMap.OnScaleListener

/** Двигает карту MapLibre и сообщает [MapCamera], где она оказалась. */
internal class CameraDriver(
    private val map: MapLibreMap,
    private val camera: MapCamera,
    private val density: Float,
) : MapCamera.Actions {

    private val zoomGoal = ZoomGoal(map.minZoomLevel..map.maxZoomLevel)
    private var pinching = false

    private val onMove = OnCameraMoveListener(::report)
    private val onIdle = OnCameraIdleListener(::report)

    /** Слежение отключают сдвиг и поворот пальцами, а масштаб нет. */
    private val onDrag = object : OnMoveListener {
        override fun onMoveBegin(detector: MoveGestureDetector) = camera.draggedByHand()
        override fun onMove(detector: MoveGestureDetector) = Unit
        override fun onMoveEnd(detector: MoveGestureDetector) = Unit
    }
    private val onTurn = object : OnRotateListener {
        override fun onRotateBegin(detector: RotateGestureDetector) = camera.draggedByHand()
        override fun onRotate(detector: RotateGestureDetector) = Unit
        override fun onRotateEnd(detector: RotateGestureDetector) = Unit
    }

    private val onPinch = object : OnScaleListener {
        override fun onScaleBegin(detector: StandardScaleGestureDetector) {
            pinching = true
            camera.caughtMe = false
            zoomGoal.forget()
        }
        override fun onScale(detector: StandardScaleGestureDetector) = Unit
        override fun onScaleEnd(detector: StandardScaleGestureDetector) {
            pinching = false
        }
    }

    init {
        camera.view?.takeIf { camera.settled }?.let { map.cameraPosition = position(it.center, it.zoom, it.bearing) }
        report()
        camera.actions = this
        map.addOnCameraMoveListener(onMove)
        map.addOnCameraIdleListener(onIdle)
        map.addOnMoveListener(onDrag)
        map.addOnRotateListener(onTurn)
        map.addOnScaleListener(onPinch)
    }

    fun release() {
        map.removeOnCameraMoveListener(onMove)
        map.removeOnCameraIdleListener(onIdle)
        map.removeOnMoveListener(onDrag)
        map.removeOnRotateListener(onTurn)
        map.removeOnScaleListener(onPinch)
        if (camera.actions === this) camera.actions = null
    }

    /** Ведёт карту за мной и, если это включено, поворачивает её за взглядом. */
    suspend fun follow(self: MapSelf?) {
        if (self != null && camera.follow == Follow.Heading) {
            self.heading.collect { follow(self.place, bearing = steady(it)) }
        } else {
            follow(self?.place, bearing = 0.0)
        }
    }

    /**
     * Куда повернуть карту за взглядом. Если только дрогнула рука или взгляд неизвестен, карта стоит:
     * иначе анимация не кончалась бы, пока телефон в руках, и он бы грелся.
     */
    private fun steady(gaze: Double?): Double {
        val now = map.cameraPosition.bearing
        return if (gaze == null || turnBetween(now, gaze) < STEADY_HAND) now else gaze
    }

    private fun follow(place: Place?, bearing: Double) {
        if (camera.follow == Follow.Off || camera.held || pinching) return
        if (place == null) {
            camera.caughtMe = false
            return straighten()
        }
        val firstTime = !camera.settled
        val zoom = if (firstTime) MapCamera.START_ZOOM else zoomGoal.orElse(map.cameraPosition.zoom)
        if (firstTime || camera.view?.isNear(place) == true) camera.caughtMe = true
        if (!firstTime && camera.view?.isAt(place, zoom, bearing) == true) return
        val next = position(place, zoom, bearing)
        if (firstTime) map.cameraPosition = next else map.easeCamera(CameraUpdateFactory.newCameraPosition(next), EASE_MS, checkGoal)
        camera.settled = true
    }

    /** Своего места ещё нет, но север сверху вернуть можно. */
    private fun straighten() {
        if (camera.follow == Follow.Place && map.cameraPosition.bearing != 0.0) turnNorth()
    }

    override fun turnNorth() = map.animateCamera(CameraUpdateFactory.bearingTo(0.0), EASE_MS)

    override fun zoomBy(step: Double) {
        val zoom = zoomGoal.step(from = map.cameraPosition.zoom, by = step)
        map.easeCamera(CameraUpdateFactory.zoomTo(zoom), EASE_MS, checkGoal)
    }

    override fun show(place: Place) {
        val zoom = zoomGoal.aim(max(zoomGoal.orElse(map.cameraPosition.zoom), MapCamera.START_ZOOM))
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(place.toLatLng(), zoom), FLY_MS, checkGoal)
        camera.settled = true
    }

    override fun pan(place: Place) {
        if (pinching) return
        val next = position(place, zoomGoal.orElse(map.cameraPosition.zoom), map.cameraPosition.bearing)
        map.easeCamera(CameraUpdateFactory.newCameraPosition(next), EASE_MS, checkGoal)
    }

    override fun fit(bounds: Bounds) {
        zoomGoal.forget()
        val width = map.width.toInt()
        val height = map.height.toInt()
        val zoom = Viewport.zoomToFit(bounds, width, height, density.toDouble(), padding = FIT_PADDING * density.toDouble())
        val next = position(bounds.center, zoom.coerceIn(map.minZoomLevel, MAX_FIT_ZOOM), bearing = 0.0)
        if (camera.settled) map.animateCamera(CameraUpdateFactory.newCameraPosition(next), FLY_MS) else map.cameraPosition = next
        camera.settled = true
    }

    /** Прерванное движение цель не отменяет: карту мог подвинуть игрок, за которым она следит. */
    private val checkGoal = object : CancelableCallback {
        override fun onCancel() = Unit
        override fun onFinish() = zoomGoal.arrived(map.cameraPosition.zoom)
    }

    /** Рассказывает экрану, что теперь видно. */
    fun report() {
        val now = map.cameraPosition
        val target = now.target ?: return
        camera.view = Viewport(
            center = Place(target.latitude, target.longitude),
            zoom = now.zoom,
            bearing = now.bearing,
            width = map.width.toInt(),
            height = map.height.toInt(),
            density = density.toDouble(),
        )
    }

    private fun position(place: Place, zoom: Double, bearing: Double) =
        CameraPosition.Builder().target(place.toLatLng()).zoom(zoom).bearing(bearing).build()

    private companion object {
        const val EASE_MS = 300
        const val FLY_MS = 700
        const val FIT_PADDING = 48
        const val MAX_FIT_ZOOM = 17.0
    }
}

internal fun Place.toLatLng() = LatLng(lat, lon)
