package app.meshmap.design

import androidx.compose.animation.core.animate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Сдвиг вслед за пальцем. Отпустили: доезжает сам, пока его снова не схватят. */
internal class Slide(private val scope: CoroutineScope, start: Float = 0f) {
    var at by mutableFloatStateOf(start)
        private set
    private var motion: Job? = null

    fun drag(to: Float) {
        motion?.cancel()
        at = to
    }

    fun glide(to: Float, then: () -> Unit = {}) {
        motion?.cancel()
        motion = scope.launch {
            animate(at, to) { value, _ -> at = value }
            then()
        }
    }
}
