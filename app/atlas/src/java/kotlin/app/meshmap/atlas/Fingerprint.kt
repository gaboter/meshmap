package app.meshmap.atlas

import java.io.File
import java.security.MessageDigest

/** SHA-256 содержимого, 64 строчных шестнадцатеричных знака. */
internal fun File.fingerprint(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
