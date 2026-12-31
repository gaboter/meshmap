@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBPeripheral

/**
 * Узнаёт номера соседей, которые в рекламе его не сообщают. Это свёрнутые iPhone: соединяемся с ними,
 * читаем номер и запоминаем. Знакомимся по одному.
 */
internal class Strangers(
    private val dialTo: (CBPeripheral, Dial.Caller) -> Dial,
    private val onEnded: (Dial) -> Unit,
    private val onKnown: (CBPeripheral, Long) -> Unit,
) {
    private class Stranger(var notBefore: Long, var failures: Int = 0)

    private val numbers = mutableMapOf<String, Long>()
    private val strangers = mutableMapOf<String, Stranger>()
    private var meeting: Meeting? = null

    /** Чей это телефон. `null`: пока неизвестно. */
    fun numberOf(device: CBPeripheral, advertised: Long?): Long? {
        if (advertised != null) {
            numbers[device.key] = advertised
            strangers.remove(device.key)
        }
        return numbers[device.key]
    }

    /** Имя приходит отдельным пакетом рекламы и может чуть опоздать, поэтому сначала немного ждём. */
    fun meet(device: CBPeripheral) {
        val stranger = strangers.getOrPut(device.key) { Stranger(uptimeMs() + PATIENCE_MS) }
        if (meeting != null || uptimeMs() < stranger.notBefore) return
        meeting = Meeting(device, stranger).also(Meeting::open)
    }

    fun stop() {
        meeting?.let { finish(it) }
    }

    private fun finish(ended: Meeting) {
        meeting = null
        ended.dial.close()
        onEnded(ended.dial)
    }

    private inner class Meeting(private val device: CBPeripheral, private val stranger: Stranger) : Dial.Caller {
        val dial = dialTo(device, this)
        private var number: Long? = null

        fun open() = dial.open()

        override fun onFound(characteristic: CBCharacteristic) = device.readValueForCharacteristic(characteristic)

        /** Рассказываем о соседе, только когда соединение разорвётся: иначе обрыв достался бы следующему. */
        override fun onReceived(bytes: ByteArray) {
            number = Air.numberOf(bytes)
            dial.hangUp()
        }

        override fun onLost(reason: String) {
            finish(this)
            val number = number
            if (number == null) {
                stranger.notBefore = uptimeMs() + (FIRST_PAUSE_MS shl stranger.failures.coerceAtMost(MAX_DOUBLINGS))
                stranger.failures++
            } else {
                numbers[device.key] = number
                strangers.remove(device.key)
                onKnown(device, number)
            }
        }
    }

    private companion object {
        const val PATIENCE_MS = 2_000L
        const val FIRST_PAUSE_MS = 15_000L

        /** Самая долгая пауза 4 минуты. */
        const val MAX_DOUBLINGS = 4
    }
}
