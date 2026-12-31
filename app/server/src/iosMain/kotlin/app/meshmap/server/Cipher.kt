package app.meshmap.server

import app.meshmap.net.toByteArray
import app.meshmap.net.toNSData
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.autoreleasepool
import platform.Foundation.NSData

/** AES-256-GCM. Из Kotlin он на iPhone недоступен, поэтому делает его Swift. */
public interface SealCalls {
    /** Подряд 12 случайных байт, шифр и метка в 16 байт. `null`: ключ не подходит. */
    public fun encrypt(key: NSData, plain: NSData): NSData?

    /** [sealed] устроено так же. `null`: ключ не тот или данные испорчены. */
    public fun decrypt(key: NSData, sealed: NSData, context: NSData): NSData?
}

/** Задать один раз при запуске, до первого обращения к серверу. */
public lateinit var sealCalls: SealCalls

// Карта состоит из сотен частей по мегабайту. Без autoreleasepool их копии копились бы до конца загрузки.

@OptIn(BetaInteropApi::class)
internal actual fun encrypt(key: ByteArray, plain: ByteArray): ByteArray = autoreleasepool {
    requireNotNull(sealCalls.encrypt(key.toNSData(), plain.toNSData())) { "Ключ не подходит" }.toByteArray()
}

@OptIn(BetaInteropApi::class)
internal actual fun decrypt(key: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray? = autoreleasepool {
    sealCalls.decrypt(key.toNSData(), sealed.toNSData(), context.toNSData())?.toByteArray()
}
