package app.meshmap.bluetooth

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirTest {
    private val numbers = listOf(0L, 1L, 0x0A0B0C0DL, 0x7FFF_FFFFL, 0x8000_0000L, 0xFFFF_FFFFL)

    @Test
    fun number_survives_both_ways_of_telling_it() {
        for (number in numbers) {
            assertEquals(number, Air.numberOf(Air.numberBytes(number)))
            assertEquals(number, Air.numberIn(Air.nameOf(number)))
        }
    }

    /** Эти байты и буквы видят другие телефоны, менять их нельзя. */
    @Test
    fun number_looks_the_same_on_every_phone() {
        assertContentEquals(byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D), Air.numberBytes(0x0A0B0C0D))
        assertContentEquals(byteArrayOf(-1, -2, 0, 1), Air.numberBytes(0xFFFE0001))
        assertEquals("0a0b0c0d", Air.nameOf(0x0A0B0C0D))
        assertEquals("00000001", Air.nameOf(1))
    }

    @Test
    fun ordinary_phone_name_is_not_a_number() {
        for (name in listOf("", "iPhone", "0a0b0c0", "0a0b0c0d1", "+a0b0c0d", "-a0b0c0d", "0a0b0c0g", " a0b0c0d")) {
            assertNull(Air.numberIn(name), name)
        }
    }

    @Test
    fun manufacturer_data_wins_and_the_name_helps_without_it() {
        val seven = Air.numberBytes(7)
        assertEquals(7, Air.peerOf(seven, null))
        assertEquals(7, Air.peerOf(seven, "00000009"))
        assertEquals(9, Air.peerOf(null, "00000009"))
        assertEquals(9, Air.peerOf(byteArrayOf(1, 2), "00000009"))
        assertNull(Air.peerOf(null, null))
        assertNull(Air.peerOf(null, "Redmi 9A"))
    }

    @Test
    fun packet_fits_into_one_attribute() {
        assertEquals(20, Air.payloadSize(23))
        assertEquals(512, Air.payloadSize(517))
    }

    @Test
    fun long_write_is_put_together_and_separate_ones_are_not() {
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        val packets = joinParts(listOf(0 to bytes(1, 2), 2 to bytes(3), 3 to bytes(4), 0 to bytes(5), 0 to bytes(6)))
        assertEquals(listOf(listOf(1, 2, 3, 4), listOf(5), listOf(6)), packets.map { packet -> packet.map { it.toInt() } })
    }
}
