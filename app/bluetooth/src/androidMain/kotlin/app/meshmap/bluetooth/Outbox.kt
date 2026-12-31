package app.meshmap.bluetooth

/**
 * Очередь на отправку. Bluetooth принимает следующий пакет только после того, как ушёл предыдущий.
 *
 * Очередь ограничена. Если сосед не успевает, лишнее выбрасывается: ядро не дождётся
 * подтверждения и пришлёт уже более свежие данные.
 */
internal class Outbox(private val transmit: (ByteArray) -> Boolean) {
    private val waiting = ArrayDeque<ByteArray>()
    private var busy = false

    fun add(packet: ByteArray) {
        if (waiting.size < CAPACITY) waiting.addLast(packet)
        next()
    }

    fun sent() {
        busy = false
        next()
    }

    private fun next() {
        while (!busy) {
            val packet = waiting.removeFirstOrNull() ?: return
            busy = transmit(packet)
        }
    }

    private companion object {
        const val CAPACITY = 256
    }
}
