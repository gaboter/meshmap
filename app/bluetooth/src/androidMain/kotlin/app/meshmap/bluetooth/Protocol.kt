package app.meshmap.bluetooth

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.ScanResult
import android.os.ParcelUuid
import java.util.UUID

/** Как Android показывает себя в эфире, см. [Air]. Идентификатор сервиса у каждого отряда свой. */
internal object Protocol {
    val CHANNEL: UUID = UUID.fromString(Air.CHANNEL)
    val NUMBER: UUID = UUID.fromString(Air.NUMBER)
    val NOTIFICATIONS_SWITCH: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val REQUESTED_MTU = 517
    const val DEFAULT_MTU = 23

    /** Ровно помещается в обычный рекламный пакет: 29 байт из 31. */
    fun advertisement(service: UUID, me: Long): AdvertiseData =
        AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(service))
            .addManufacturerData(Air.MANUFACTURER, Air.numberBytes(me))
            .build()

    fun peerOf(result: ScanResult): Long? =
        result.scanRecord?.let { Air.peerOf(it.getManufacturerSpecificData(Air.MANUFACTURER), it.deviceName) }

    fun service(uuid: UUID): BluetoothGattService {
        val channel = BluetoothGattCharacteristic(
            CHANNEL,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        channel.addDescriptor(
            BluetoothGattDescriptor(
                NOTIFICATIONS_SWITCH,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            ),
        )
        val number = BluetoothGattCharacteristic(
            NUMBER,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        return BluetoothGattService(uuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(channel)
            // После канала, чтобы он остался на прежнем месте: его могли запомнить телефоны соседей.
            addCharacteristic(number)
        }
    }
}
