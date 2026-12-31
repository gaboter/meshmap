@file:SuppressLint("MissingPermission")

package app.meshmap.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseSettings
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.warn
import java.util.UUID

/** Постоянно сообщает соседям, что мы рядом. */
internal class Beacon(private val adapter: BluetoothAdapter, private val journal: Journal) {

    private val callback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            // Не страшно: такой телефон сам подключится к тем, кого услышит.
            journal.warn(Part.Bluetooth, "beacon_failed", "Телефон не может показать себя соседям", "code" to errorCode)
        }
    }

    fun start(service: UUID, me: Long) {
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        adapter.bluetoothLeAdvertiser?.startAdvertising(settings, Protocol.advertisement(service, me), callback)
            ?: journal.warn(Part.Bluetooth, "beacon_unsupported", "Телефон не умеет показывать себя соседям")
    }

    fun stop() {
        if (adapter.isEnabled) adapter.bluetoothLeAdvertiser?.stopAdvertising(callback)
    }
}
