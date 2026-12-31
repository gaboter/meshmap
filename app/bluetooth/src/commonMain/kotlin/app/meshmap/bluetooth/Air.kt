package app.meshmap.bluetooth

/**
 * Что в эфире одинаково у Android и iPhone.
 *
 * Номер игрока сосед узнаёт из рекламы: Android кладёт его в данные производителя, а iPhone
 * рекламировать их не умеет и называется этим номером. У свёрнутого iPhone из рекламы пропадает
 * и имя, поэтому тот же номер можно ещё и прочитать, соединившись.
 */
internal object Air {
    /** Единственный канал: сосед пишет в него, а мы отвечаем уведомлениями. */
    const val CHANNEL = "6d657368-6d61-4070-8001-000000000001"

    /** Номер игрока, только для чтения. */
    const val NUMBER = "6d657368-6d61-4070-8001-000000000002"

    /** Номер для испытаний и компаний без собственного, других данных по нему не ждут. */
    const val MANUFACTURER = 0xFFFF

    /** Так Bluetooth отвечает, когда измерить сигнал не вышло. */
    const val NO_RSSI = 127

    const val MAX_ATTRIBUTE = 512
    private const val ATTRIBUTE_HEADER = 3
    private const val NAME_LENGTH = 2 * Int.SIZE_BYTES
    private const val HEX = 16

    fun payloadSize(mtu: Int): Int = (mtu - ATTRIBUTE_HEADER).coerceAtMost(MAX_ATTRIBUTE)

    /** Старший байт впереди. */
    fun numberBytes(player: Long): ByteArray =
        ByteArray(Int.SIZE_BYTES) { (player shr 8 * (Int.SIZE_BYTES - 1 - it)).toByte() }

    fun numberOf(bytes: ByteArray): Long? =
        bytes.takeIf { it.size == Int.SIZE_BYTES }?.fold(0L) { number, byte -> (number shl 8) or (byte.toLong() and 0xFF) }

    fun nameOf(player: Long): String = player.toString(HEX).padStart(NAME_LENGTH, '0')

    /** Имя, которое дал телефону владелец, номером не считаем. */
    fun numberIn(name: String): Long? =
        name.takeIf { it.length == NAME_LENGTH && it.all { char -> char in '0'..'9' || char.lowercaseChar() in 'a'..'f' } }?.toLong(HEX)

    fun peerOf(manufacturerData: ByteArray?, name: String?): Long? =
        manufacturerData?.let(::numberOf) ?: name?.let(::numberIn)
}

/** Собирает длинные записи: они приходят частями, у продолжения сдвиг [Pair.first] больше нуля. */
internal fun joinParts(parts: List<Pair<Int, ByteArray>>): List<ByteArray> =
    parts.fold(emptyList()) { packets, (offset, bytes) ->
        val last = packets.lastOrNull()
        if (offset > 0 && last?.size == offset) packets.dropLast(1) + listOf(last + bytes) else packets + listOf(bytes)
    }
