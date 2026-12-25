package app.meshmap.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.delay

/** Текущее время, миллисекунды Unix. Обновляется раз в секунду, пока экран виден. */
@Composable
public fun rememberClock(): State<Long> = produceState(currentTimeMs()) {
    while (true) {
        delay(1_000)
        value = currentTimeMs()
    }
}

@OptIn(ExperimentalTime::class)
private fun currentTimeMs() = Clock.System.now().toEpochMilliseconds()
