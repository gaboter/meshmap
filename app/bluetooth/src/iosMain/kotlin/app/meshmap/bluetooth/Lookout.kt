@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerScanOptionAllowDuplicatesKey
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBUUID
import platform.darwin.dispatch_queue_t

/**
 * Ищет соседей.
 *
 * Свёрнутому приложению iOS сообщает о каждом соседе один раз за поиск, а ядро забывает того, кого
 * не слышно 20 секунд. Поэтому в фоне поиск часто начинается заново.
 */
internal class Lookout(private val central: CBCentralManager, queue: dispatch_queue_t, private val service: CBUUID) {
    private var hidden = false
    private val reportedAt = mutableMapOf<Long, Long>()
    private val restart = Alarm(queue, ::start)

    fun start() {
        halt()
        central.scanForPeripheralsWithServices(listOf(service), mapOf(CBCentralManagerScanOptionAllowDuplicatesKey to true))
        restart.set(if (hidden) HIDDEN_RESTART_MS else RESTART_EVERY_MS)
    }

    fun stop() {
        restart.cancel()
        halt()
    }

    /** Приложение свернули или вернули на экран. */
    fun setHidden(value: Boolean) {
        if (hidden == value) return
        hidden = value
        start()
    }

    /** Пора ли снова рассказать ядру об этом соседе. */
    fun isDue(peer: Long): Boolean {
        val now = uptimeMs()
        val last = reportedAt[peer]
        if (last != null && now - last < REPORT_EVERY_MS) return false
        reportedAt[peer] = now
        return true
    }

    private fun halt() {
        if (central.state == CBManagerStatePoweredOn) central.stopScan()
    }

    private companion object {
        const val REPORT_EVERY_MS = 2_000L
        const val HIDDEN_RESTART_MS = 8_000L
        const val RESTART_EVERY_MS = 5 * 60_000L
    }
}
