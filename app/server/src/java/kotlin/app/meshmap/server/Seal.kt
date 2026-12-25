package app.meshmap.server

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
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

    /** Файл, запечатанный по частям. Обрезать его или поменять части местами нельзя: у каждой записан номер. */
    fun openFile(sealed: InputStream, plain: OutputStream) {
        val input = DataInputStream(sealed.buffered())
        var number = 0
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
            plain.write(open(part, context) ?: throw IOException("Часть $number не открылась"))
            length = next ?: return
            number++
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG * 8, nonce)) }

    private companion object {
        const val NONCE = 12
        const val TAG = 16
        const val MAX_PART = 1024 * 1024 + NONCE + TAG
        val NO_CONTEXT = ByteArray(0)
        val random = SecureRandom()
    }
}
