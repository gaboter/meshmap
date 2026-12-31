@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.meshmap.bluetooth

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreBluetooth.CBPeer
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSProcessInfo
import platform.Foundation.create
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_after
import platform.darwin.dispatch_queue_t
import platform.darwin.dispatch_time
import platform.posix.memcpy

/** Будильник, который звонит в очереди [queue]. Новый завод отменяет прежний. */
internal class Alarm(private val queue: dispatch_queue_t, private val ring: () -> Unit) {
    private var turn = 0

    fun set(delayMs: Long) {
        val mine = ++turn
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, delayMs * NSEC_PER_MSEC.toLong()), queue) {
            if (mine == turn) ring()
        }
    }

    fun cancel() {
        turn++
    }
}

internal fun uptimeMs(): Long = (NSProcessInfo.processInfo.systemUptime * 1000).toLong()

/** Телефон, каким его знает эта система. Адреса iOS не показывает. */
internal val CBPeer.key: String get() = identifier.UUIDString

internal val NSError?.reason: String get() = if (this == null) "обрыв" else "обрыв, код $code"

internal fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

internal fun NSData.toByteArray(): ByteArray {
    val bytes = ByteArray(length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}
