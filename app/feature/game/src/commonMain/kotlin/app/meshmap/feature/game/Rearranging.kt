package app.meshmap.feature.game

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import app.meshmap.preferences.Spot

/** Расстановка кнопок: что уже сдвинули и что сейчас под пальцем. Сохраняет её экран. */
internal class Rearranging(private val set: ControlSet, val area: Rect, private val landscape: Boolean, start: Map<String, Spot>) {
    var moved: Map<String, Spot> by mutableStateOf(start)
        private set

    /** Размер плашки известен, только когда она нарисована. */
    var plate: Size by mutableStateOf(set.plate)

    val places: Map<MapControl, Rect> by derivedStateOf { arrange(usualPlaces(set.copy(plate = plate), area, landscape), moved, area) }

    /** Кнопка под пальцем. */
    var taken: MapControl? by mutableStateOf(null)
        private set

    /** Где кнопка была бы под пальцем, если бы не притягивалась. */
    private var free by mutableStateOf(Rect.Zero)

    /** Куда встанет взятая кнопка, если её отпустить. */
    val pulled: Pulled by derivedStateOf { pull(free.inside(area), others, area) }

    private val others get() = places.filterKeys { it != taken }.values

    fun take(control: MapControl) {
        if (taken != null) return
        free = places.getValue(control)
        taken = control
    }

    fun drag(control: MapControl, by: Offset) {
        if (taken == control) free = free.translate(by)
    }

    fun drop(control: MapControl) {
        if (taken != control) return
        moved = moved + (control.key to nearestFree(pulled.place, others, area).toSpot(area))
        taken = null
    }

    fun reset() {
        moved = emptyMap()
    }
}
