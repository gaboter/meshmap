package app.meshmap.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.meshmap.engine.Place
import app.meshmap.geo.Bounds
import app.meshmap.geo.Viewport
import app.meshmap.geo.turnBetween

/** Как карта ведёт себя за игроком. */
public enum class Follow {
    /** Карту двигает только игрок. */
    Off,

    /** Я всегда в центре, север сверху. */
    Place,

    /** Я в центре, вверху то, на что я смотрю. */
    Heading,
}

/** Положение карты. Живёт дольше экрана, поэтому при возврате карта там же, где была. */
@Stable
public class MapCamera(follow: Follow = Follow.Place, start: Viewport? = null) {
    public var follow: Follow by mutableStateOf(follow)
        private set

    /** Что сейчас видно. Меняется на каждом кадре движения. `null`, пока карта не появилась. */
    public var view: Viewport? by mutableStateOf(start)
        internal set

    /** Карта временно стоит на месте, даже если следит за мной: игрок выбирает точку на ней. */
    public var held: Boolean by mutableStateOf(false)

    /** Место, которое попросили показать. `null`, если карту с тех пор двигали. */
    private var shown: Place? by mutableStateOf(null)

    /** Карта держит на виду то, что её попросили показать. */
    public val watching: Boolean get() = shown != null

    /** Север не сверху. За взглядом карта поворачивается постоянно, и там это верно, даже когда человек смотрит на север. */
    public val turned: Boolean by derivedStateOf {
        this.follow == Follow.Heading || turnBetween(view?.bearing ?: 0.0, 0.0) > STRAIGHT
    }

    /** Карту уже показывали в осмысленном месте. До этого на экране весь мир. */
    internal var settled: Boolean = start != null

    /** Карта доехала до меня и дальше держит меня посередине. */
    internal var caughtMe: Boolean by mutableStateOf(false)

    /** Я стою ровно в середине экрана, а карта движется подо мной. */
    internal val carriesMe: Boolean get() = caughtMe && follow != Follow.Off && !held

    internal var actions: Actions? = null
        set(value) {
            field = value
            value?.let { ready -> pending?.invoke(ready) }
            pending = null
        }

    /** Просьба, которая пришла раньше, чем появилась карта. */
    private var pending: ((Actions) -> Unit)? = null

    /** Первое нажатие ведёт карту за мной, второе ещё и поворачивает её, третье возвращает к первому. */
    public fun nextFollow() {
        shown = null
        follow = if (follow == Follow.Place) Follow.Heading else Follow.Place
    }

    /** Вернуть север вверх. Карта остаётся на месте, а если шла за мной, то идёт и дальше. */
    public fun turnNorth() {
        if (follow == Follow.Heading) follow = Follow.Place else actions?.turnNorth()
    }

    public fun zoomIn(): Unit = zoomBy(1.0)

    public fun zoomOut(): Unit = zoomBy(-1.0)

    /** Показать место, больше не следуя за мной. */
    public fun show(place: Place) {
        stopFollowing()
        shown = place
        perform { it.show(place) }
    }

    /** Показанное сдвинулось: карта едет за ним, масштаб остаётся каким его выбрал игрок. */
    public fun keepShowing(place: Place) {
        if (shown == null || shown == place) return
        shown = place
        perform { it.pan(place) }
    }

    /** Больше ни за чем не следить, карта остаётся на месте. */
    public fun release() {
        shown = null
    }

    /** Показать всю область. */
    public fun fit(bounds: Bounds) {
        stopFollowing()
        shown = null
        perform { it.fit(bounds) }
    }

    internal fun draggedByHand() {
        stopFollowing()
        shown = null
        settled = true
    }

    private fun stopFollowing() {
        follow = Follow.Off
        caughtMe = false
    }

    private fun zoomBy(step: Double) {
        actions?.zoomBy(step)
    }

    private fun perform(request: (Actions) -> Unit) {
        actions?.let(request) ?: run { pending = request }
    }

    internal interface Actions {
        fun zoomBy(step: Double)
        fun turnNorth()
        fun show(place: Place)
        fun pan(place: Place)
        fun fit(bounds: Bounds)
    }

    public companion object {
        internal const val START_ZOOM = 15.0

        /** Меньший поворот на глаз не заметен, градусы. */
        private const val STRAIGHT = 0.5
    }
}
