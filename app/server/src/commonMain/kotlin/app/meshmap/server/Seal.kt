package app.meshmap.server

import kotlin.io.encoding.Base64
import okio.Buffer
import okio.BufferedSource
import okio.EOFException
import okio.IOException

/** «Запечатано» из `docs/SERVER_PROTOCOL.md`: 12 случайных байт, шифр AES-256-GCM и метка. */
internal class Seal(base64Key: String) {
    private val key = BASE64.decode(base64Key)

    fun close(plain: ByteArray): ByteArray = encrypt(key, plain)

    /** `null`: ключ не тот или данные испорчены. */
    fun open(sealed: ByteArray, context: ByteArray = NO_CONTEXT): ByteArray? =
        if (sealed.size < NONCE + TAG) null else decrypt(key, sealed, context)

    /** Файл, запечатанный по частям, начиная с части [first]. Обрезать его или поменять части местами нельзя: у каждой записан номер. */
    fun openFile(sealed: BufferedSource, first: Int = 0, onPart: (ByteArray) -> Unit) {
        var number = first
        var length = sealed.readInt()
        while (true) {
            if (length !in NONCE + TAG..MAX_PART) throw IOException("Неверная длина части $number: $length")
            val part = sealed.readByteArray(length.toLong())
            val next = try {
                sealed.readInt()
            } catch (_: EOFException) {
                null
            }
            val context = Buffer().writeInt(number).writeByte(if (next == null) 1 else 0).readByteArray()
            onPart(open(part, context) ?: throw IOException("Часть $number не открылась"))
            length = next ?: return
            number++
        }
    }

    companion object {
        /** Части файла такого размера, последняя короче. */
        const val PART = 1024 * 1024

        const val NONCE = 12
        const val TAG = 16
        private const val MAX_PART = PART + NONCE + TAG
        private val NO_CONTEXT = ByteArray(0)
    }
}

/** Знаки `=` в конце может и не быть. */
internal val BASE64: Base64 = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

/** Возвращает подряд случайные байты, шифр и метку. */
internal expect fun encrypt(key: ByteArray, plain: ByteArray): ByteArray

/** Открывает то, что закрыл [encrypt]. `null`: ключ не тот или данные испорчены. */
internal expect fun decrypt(key: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray?
