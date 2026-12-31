package app.meshmap.server

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()

internal actual fun encrypt(key: ByteArray, plain: ByteArray): ByteArray {
    val nonce = ByteArray(Seal.NONCE).also(random::nextBytes)
    return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plain)
}

internal actual fun decrypt(key: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray? = try {
    cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(Seal.NONCE))
        .apply { updateAAD(context) }
        .doFinal(sealed, Seal.NONCE, sealed.size - Seal.NONCE)
} catch (_: GeneralSecurityException) {
    null
}

private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray) =
    Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(Seal.TAG * 8, nonce)) }
