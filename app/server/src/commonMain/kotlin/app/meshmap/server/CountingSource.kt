package app.meshmap.server

import okio.Buffer
import okio.ForwardingSource
import okio.Source

/** Говорит, сколько байт уже прочитано: не чаще чем раз в [STEP] байт и ещё раз в конце. */
internal class CountingSource(source: Source, private val onRead: (total: Long) -> Unit) : ForwardingSource(source) {
    private var total = 0L
    private var told = 0L

    override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also(::count)

    private fun count(bytes: Long) {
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
