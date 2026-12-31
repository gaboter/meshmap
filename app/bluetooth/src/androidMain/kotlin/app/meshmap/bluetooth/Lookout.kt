@file:SuppressLint("MissingPermission")

package app.meshmap.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.ParcelUuid
import android.os.SystemClock
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import java.util.UUID

/**
 * Ищет соседей.
 *
 * Поиск всегда с фильтром: без него Android останавливает его при погашенном экране.
 * Раз в несколько минут поиск перезапускается, иначе система тихо переводит долгий поиск
 * в режим, где он сам ничего не находит.
 */
internal class Lookout(
    private val adapter: BluetoothAdapter,
    private val handler: Handler,
    private val journal: Journal,
    private val onSeen: (peer: Long, device: BluetoothDevice, rssi: Int?) -> Unit,
) {
    private var filter: ScanFilter? = null
    private var alone = true
    private var startedAt = 0L
    private val reportedAt = mutableMapOf<Long, Long>()

    private val restart = Runnable { launch() }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { report(result) }
        }

        override fun onScanFailed(errorCode: Int) {
            journal.warn(Part.Bluetooth, "scan_failed", "Поиск соседей не запустился", "code" to errorCode)
            handler.post { schedule(RETRY_MS) }
        }
    }

    fun start(service: UUID) {
        filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(service)).build()
        launch()
    }

    fun stop() {
        handler.removeCallbacks(restart)
        halt()
        filter = null
        reportedAt.clear()
    }

    /** Пока рядом никого, ищем чаще. */
    fun setAlone(value: Boolean) {
        if (alone == value) return
        alone = value
        if (filter == null) return
        // Android разрешает не больше пяти запусков за 30 секунд.
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        schedule((MIN_RESTART_MS - elapsed).coerceAtLeast(0))
    }

    private fun launch() {
        val filter = filter ?: return
        halt()
        val mode = if (alone) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_BALANCED
        val settings = ScanSettings.Builder().setScanMode(mode).build()
        adapter.bluetoothLeScanner?.startScan(listOf(filter), settings, callback)
        startedAt = SystemClock.elapsedRealtime()
        schedule(RESTART_EVERY_MS)
    }

    private fun halt() {
        if (adapter.isEnabled) adapter.bluetoothLeScanner?.stopScan(callback)
    }

    private fun schedule(delay: Long) {
        handler.removeCallbacks(restart)
        handler.postDelayed(restart, delay)
    }

    private fun report(result: ScanResult) {
        val peer = Protocol.peerOf(result) ?: return
        val now = SystemClock.elapsedRealtime()
        val last = reportedAt[peer]
        if (last != null && now - last < REPORT_EVERY_MS) return
        reportedAt[peer] = now
        onSeen(peer, result.device, result.rssi.takeIf { it < NO_RSSI })
    }

    private companion object {
        /** Так Android отвечает, когда измерить не вышло. */
        const val NO_RSSI = 127
        const val REPORT_EVERY_MS = 2_000L
        const val MIN_RESTART_MS = 8_000L
        const val RETRY_MS = 30_000L
        const val RESTART_EVERY_MS = 5 * 60_000L
    }
}
