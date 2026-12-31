package app.meshmap.atlas

import kotlin.time.TimeSource

/** Время с этого мига. */
private fun stopwatch(): () -> Long = TimeSource.Monotonic.markNow().let { start -> { start.elapsedNow().inWholeMilliseconds } }

/** Дописывает к загрузкам их скорость за последние секунды. [now] в миллисекундах. */
internal class SpeedMeter(private val now: () -> Long = stopwatch()) {
    private class Sample(val at: Long, val bytes: Long)

    private val samples = HashMap<String, ArrayDeque<Sample>>()

    fun measure(maps: List<IncomingMap>): List<IncomingMap> {
        samples.keys.retainAll(maps.filter { it.state is IncomingState.Loading }.map { it.id }.toSet())
        return maps.map { map ->
            val state = map.state as? IncomingState.Loading ?: return@map map
            map.copy(state = state.copy(speed = speed(map.id, (map.bytes * state.progress.toDouble()).toLong())))
        }
    }

    private fun speed(id: String, bytes: Long): Long? {
        val now = now()
        val past = samples.getOrPut(id, ::ArrayDeque)
        if (past.isEmpty() || now - past.last().at >= STEP_MS) past += Sample(now, bytes)
        while (past.size > 1 && now - past[1].at >= WINDOW_MS) past.removeFirst()
        val first = past.first()
        val passed = now - first.at
        return if (passed < SHORTEST_MS) null else ((bytes - first.bytes) * 1_000 / passed).coerceAtLeast(0)
    }

    private companion object {
        const val STEP_MS = 250
        const val WINDOW_MS = 5_000
        const val SHORTEST_MS = 1_000
    }
}
