package app.meshmap.map

import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Viewport
import app.meshmap.geo.turnBetween
import kotlin.math.max
import kotlin.math.roundToInt

/** Двигает карту MapLibre и сообщает [MapCamera], где она оказалась. */
internal class CameraDriver(
    private val board: MapBoard,
    private val camera: MapCamera,
    private val density: Float,
) : MapCamera.Actions {

    private val zoomGoal = ZoomGoal(MIN_ZOOM..MAX_ZOOM)
    private var pinching = false

    init {
        camera.view?.takeIf { camera.settled }?.let { board.jump(MapSpot(it.center, it.zoom, it.bearing)) }
        report()
        camera.actions = this
    }

    fun release() {
        if (camera.actions === this) camera.actions = null
    }

    /** Слежение отключают сдвиг и поворот пальцами, а масштаб нет. */
    fun movedByHand() = camera.draggedByHand()

    fun pinch(on: Boolean) {
        pinching = on
        if (!on) return
        camera.caughtMe = false
        zoomGoal.forget()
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
        val now = board.spot.bearing
        return if (gaze == null || turnBetween(now, gaze) < STEADY_HAND) now else gaze
    }

    private fun follow(place: Place?, bearing: Double) {
        if (camera.follow == Follow.Off || camera.held || pinching) return
        if (place == null) {
            camera.caughtMe = false
            return straighten()
        }
        val firstTime = !camera.settled
        val zoom = if (firstTime) MapCamera.START_ZOOM else zoomGoal.orElse(board.spot.zoom)
        if (firstTime || camera.view?.isNear(place) == true) camera.caughtMe = true
        if (!firstTime && camera.view?.isAt(place, zoom, bearing) == true) return
        val next = MapSpot(place, zoom, bearing)
        if (firstTime) board.jump(next) else ease(next)
        camera.settled = true
    }

    /** Своего места ещё нет, но север сверху вернуть можно. */
    private fun straighten() {
        if (camera.follow == Follow.Place && board.spot.bearing != 0.0) turnNorth()
    }

    override fun turnNorth() = board.ease(board.spot.copy(bearing = 0.0), EASE_S) {}

    override fun zoomBy(step: Double) {
        val now = board.spot
        ease(now.copy(zoom = zoomGoal.step(from = now.zoom, by = step)))
    }

    override fun show(place: Place) {
        val now = board.spot
        val zoom = zoomGoal.aim(max(zoomGoal.orElse(now.zoom), MapCamera.START_ZOOM))
        board.fly(MapSpot(place, zoom, now.bearing), FLY_S, ::checkGoal)
        camera.settled = true
    }

    override fun pan(place: Place) {
        if (pinching) return
        val now = board.spot
        ease(MapSpot(place, zoomGoal.orElse(now.zoom), now.bearing))
    }

    override fun fit(bounds: Bounds) {
        zoomGoal.forget()
        val now = board.viewport(density)
        val zoom = Viewport.zoomToFit(bounds, now.width, now.height, now.density, padding = FIT_PADDING * now.density)
        val next = MapSpot(bounds.center, zoom.coerceIn(MIN_ZOOM, MAX_FIT_ZOOM), bearing = 0.0)
        if (camera.settled) board.fly(next, FLY_S) {} else board.jump(next)
        camera.settled = true
    }

    private fun ease(to: MapSpot) = board.ease(to, EASE_S, ::checkGoal)

    /** Прерванное движение цель не отменяет: карту мог подвинуть игрок, за которым она следит. */
    private fun checkGoal() = zoomGoal.arrived(board.spot.zoom)

    /** Рассказывает экрану, что теперь видно. */
    fun report() {
        camera.view = board.viewport(density)
    }

    private companion object {
        const val EASE_S = 0.3
        const val FLY_S = 0.7
        const val FIT_PADDING = 48
        const val MAX_FIT_ZOOM = 17.0
    }
}

/** Что видно на карте сейчас. Карта считает в точках экрана, а остальной код в пикселях. */
internal fun MapBoard.viewport(density: Float): Viewport {
    val now = spot
    return Viewport(
        center = now.place,
        zoom = now.zoom,
        bearing = now.bearing,
        width = (width * density).roundToInt(),
        height = (height * density).roundToInt(),
        density = density.toDouble(),
    )
}
