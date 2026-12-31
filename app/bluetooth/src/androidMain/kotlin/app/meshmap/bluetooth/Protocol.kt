package app.meshmap.bluetooth

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.ScanResult
import android.os.ParcelUuid
import java.nio.ByteBuffer
import java.util.UUID

/** Как meshmap выглядит в эфире. Идентификатор сервиса у каждого отряда свой. */
internal object Protocol {
    /** Единственный канал: сосед пишет в него, а мы отвечаем уведомлениями. */
    val CHANNEL: UUID = UUID.fromString("6d657368-6d61-4070-8001-000000000001")
    val NOTIFICATIONS_SWITCH: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val REQUESTED_MTU = 517
    const val DEFAULT_MTU = 23
    private const val ATTRIBUTE_HEADER = 3
    private const val MAX_ATTRIBUTE = 512

    /** Номер для испытаний и компаний без собственного, других данных по нему не ждут. */
    private const val MANUFACTURER = 0xFFFF

    fun payloadSize(mtu: Int): Int = (mtu - ATTRIBUTE_HEADER).coerceAtMost(MAX_ATTRIBUTE)

    /** Ровно помещается в обычный рекламный пакет: 29 байт из 31. */
    fun advertisement(service: UUID, me: Long): AdvertiseData =
        AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(service))
            .addManufacturerData(MANUFACTURER, ByteBuffer.allocate(Int.SIZE_BYTES).putInt(me.toInt()).array())
            .build()

    fun peerOf(result: ScanResult): Long? =
        result.scanRecord
            ?.getManufacturerSpecificData(MANUFACTURER)
            ?.takeIf { it.size == Int.SIZE_BYTES }
            ?.let { ByteBuffer.wrap(it).int.toLong() and 0xFFFF_FFFFL }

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
        return BluetoothGattService(uuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply { addCharacteristic(channel) }
    }
}
