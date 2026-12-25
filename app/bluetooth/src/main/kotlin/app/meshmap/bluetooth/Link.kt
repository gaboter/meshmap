package app.meshmap.bluetooth

/** Готовое соединение с соседом. */
internal interface Link {
    val id: Int
    fun send(packet: ByteArray)
    /** [reason] попадает только в журнал. */
    fun close(reason: String)
}
