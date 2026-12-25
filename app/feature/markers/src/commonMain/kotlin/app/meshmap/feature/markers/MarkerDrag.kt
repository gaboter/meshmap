package app.meshmap.feature.markers

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import app.meshmap.markers.Choice
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.WheelGeometry

/** Метка, которую тащат пальцем. Все места отсчитываются от угла [area], общего для колеса и списка. */
@Stable
internal class MarkerDrag {
    var choice by mutableStateOf<Choice?>(null)
        private set
    var finger by mutableStateOf(Offset.Zero)
        private set

    var area by mutableStateOf<LayoutCoordinates?>(null)
    var geometry by mutableStateOf<WheelGeometry?>(null)
    private var wheel by mutableStateOf(Rect.Zero)
    private var zone by mutableStateOf(Rect.Zero)

    /** Место в колесе под пальцем. */
    val slot: Int? get() = if (choice == null) null else geometry?.indexAt(finger - wheel.topLeft)
    val overZone: Boolean get() = choice != null && zone.contains(finger)

    fun wheelAt(place: LayoutCoordinates) {
        wheel = boundsOf(place)
    }

    fun zoneAt(place: LayoutCoordinates) {
        zone = boundsOf(place)
    }

    fun lift(choice: Choice) {
        this.choice = choice
    }

    fun move(source: LayoutCoordinates?, at: Offset) {
        val area = area
        if (area != null && source != null) finger = area.localPositionOf(source, at)
    }

    /** Набор после того, как метку отпустили. Мимо всех мест: всё остаётся как было. */
    fun drop(kit: MarkerKit): MarkerKit {
        val lifted = choice ?: return kit
        val slot = slot
        val changed = when {
            slot != null -> kit.place(lifted, slot)
            overZone -> kit.toSpare(lifted)
            else -> kit
        }
        cancel()
        return changed
    }

    fun cancel() {
        choice = null
    }

    private fun boundsOf(place: LayoutCoordinates) = area?.localBoundingBoxOf(place, clipBounds = false) ?: Rect.Zero
}

/** Отсюда метку можно поднять, если удержать палец. [choiceAt]: какая метка под ним лежит. */
@Composable
internal fun Modifier.liftable(drag: MarkerDrag, onDrop: () -> Unit, choiceAt: (Offset) -> Choice?): Modifier {
    val currentChoice by rememberUpdatedState(choiceAt)
    val currentDrop by rememberUpdatedState(onDrop)
    var source by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { source = it }.pointerInput(drag) {
        // Второй палец не должен перехватить метку у первого.
        var mine = false
        detectDragGesturesAfterLongPress(
            onDragStart = { at ->
                val choice = currentChoice(at)
                mine = choice != null && drag.choice == null
                if (choice != null && mine) {
                    drag.move(source, at)
                    drag.lift(choice)
                }
            },
            onDrag = { change, _ -> if (mine) drag.move(source, change.position) },
            onDragEnd = { if (mine) currentDrop() },
            onDragCancel = { if (mine) drag.cancel() },
        )
    }
}
