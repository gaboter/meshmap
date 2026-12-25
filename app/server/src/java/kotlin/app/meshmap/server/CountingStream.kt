package app.meshmap.server

import java.io.FilterInputStream
import java.io.InputStream

/** Говорит, сколько байт уже прочитано: не чаще чем раз в [STEP] байт и ещё раз в конце. */
internal class CountingStream(source: InputStream, private val onRead: (total: Long) -> Unit) : FilterInputStream(source) {
    private var total = 0L
    private var told = 0L

    override fun read(): Int = super.read().also { count(if (it < 0) -1 else 1) }

    override fun read(into: ByteArray, offset: Int, length: Int): Int = super.read(into, offset, length).also(::count)

    private fun count(bytes: Int) {
        if (bytes > 0) total += bytes
        if (total - told >= STEP || (bytes < 0 && total > told)) {
            told = total
            onRead(total)
        }
    }

    private companion object {
        const val STEP = 32 * 1024
    }
}
