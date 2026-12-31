@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.bluetooth

import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSError

/** Постоянно сообщает соседям, что мы рядом. */
internal class Beacon(private val manager: CBPeripheralManager, private val journal: Journal) {

    /** Идентификатор и имя занимают 18 + 10 байт: ровно столько iOS и даёт. */
    fun start(service: CBUUID, me: Long) {
        // Повторный запуск без остановки iOS считает ошибкой.
        manager.stopAdvertising()
        manager.startAdvertising(
            mapOf(CBAdvertisementDataServiceUUIDsKey to listOf(service), CBAdvertisementDataLocalNameKey to Air.nameOf(me)),
        )
    }

    fun stop() {
        if (manager.state == CBManagerStatePoweredOn) manager.stopAdvertising()
    }

    fun onStarted(error: NSError?) {
        // Не страшно: такой телефон сам подключится к тем, кого услышит.
        if (error != null) journal.warn(Part.Bluetooth, "beacon_failed", "Телефон не может показать себя соседям", "code" to error.code)
    }
}
