package app.meshmap.server

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** «Запечатано» из `docs/SERVER_PROTOCOL.md`: 12 случайных байт, шифр AES-256-GCM и метка. */
internal class Seal(base64Key: String) {
    private val key = SecretKeySpec(Base64.getDecoder().decode(base64Key), "AES")

    fun close(plain: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(plain)
    }

    /** `null`: ключ не тот или данные испорчены. */
    fun open(sealed: ByteArray, context: ByteArray = NO_CONTEXT): ByteArray? {
        if (sealed.size < NONCE + TAG) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, sealed.copyOf(NONCE))
                .apply { updateAAD(context) }
                .doFinal(sealed, NONCE, sealed.size - NONCE)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    /** Файл, запечатанный по частям, начиная с части [first]. Обрезать его или поменять части местами нельзя: у каждой записан номер. */
    fun openFile(sealed: InputStream, first: Int = 0, onPart: (ByteArray) -> Unit) {
        val input = DataInputStream(sealed.buffered())
        var number = first
        var length = input.readInt()
        while (true) {
            if (length !in NONCE + TAG..MAX_PART) throw IOException("Неверная длина части $number: $length")
            val part = ByteArray(length).also(input::readFully)
            val next = try {
                input.readInt()
            } catch (_: EOFException) {
                null
            }
            val context = ByteBuffer.allocate(5).putInt(number).put(if (next == null) 1 else 0).array()
            onPart(open(part, context) ?: throw IOException("Часть $number не открылась"))
            length = next ?: return
            number++
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG * 8, nonce)) }

    companion object {
        /** Части файла такого размера, последняя короче. */
        const val PART = 1024 * 1024

        private const val NONCE = 12
        private const val TAG = 16
        private const val MAX_PART = PART + NONCE + TAG
        private val NO_CONTEXT = ByteArray(0)
        private val random = SecureRandom()
    }
}
