package se.idealvision.viska.voice.audio

import org.junit.Assert.*
import org.junit.Test

class OggOpusWriterTest {
    private fun number(bytes: ByteArray, offset: Int, count: Int): Long =
        (0 until count).fold(0L) { value, i -> value or ((bytes[offset + i].toLong() and 255) shl (i * 8)) }

    private fun pages(stream: ByteArray): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        var pos = 0
        while (pos < stream.size) {
            assertEquals("OggS", String(stream, pos, 4, Charsets.US_ASCII))
            val segments = stream[pos + 26].toInt() and 255
            val size = 27 + segments + (0 until segments).sumOf { stream[pos + 27 + it].toInt() and 255 }
            result.add(stream.copyOfRange(pos, pos + size)); pos += size
        }
        assertEquals(stream.size, pos)
        return result
    }

    // Independent bit-by-bit, MSB-first implementation of Ogg's non-reflected CRC.
    private fun crc(page: ByteArray): Long {
        val copy = page.copyOf()
        for (i in 22..25) copy[i] = 0
        var state = 0L
        for (byte in copy) {
            for (bit in 7 downTo 0) {
                val carry = ((state ushr 31) xor ((byte.toInt() ushr bit) and 1).toLong()) != 0L
                state = (state shl 1) and 0xffffffffL
                if (carry) state = state xor 0x04c11db7L
            }
        }
        return state
    }

    @Test fun headersAudioSequenceGranulesAndCrc() {
        val writer = OggOpusWriter(serial = 123)
        val stream = writer.header() + writer.packet(byteArrayOf((19 shl 3).toByte(), 0)) +
            writer.packet(byteArrayOf(((19 shl 3) or 3).toByte(), 3, 0)) + writer.finish()
        val pages = pages(stream)
        assertEquals(5, pages.size)
        pages.forEachIndexed { index, page ->
            assertEquals(index.toLong(), number(page, 18, 4))
            assertEquals(123L, number(page, 14, 4))
            assertEquals(crc(page), number(page, 22, 4))
        }
        assertEquals(2, pages[0][5].toInt())
        assertEquals(4, pages.last()[5].toInt())
        assertEquals("OpusHead", String(pages[0], 28, 8, Charsets.US_ASCII))
        assertEquals("OpusTags", String(pages[1], 28, 8, Charsets.US_ASCII))
        assertEquals(960L, number(pages[2], 6, 8))
        assertEquals(3840L, number(pages[3], 6, 8))
        assertEquals(3840L, number(pages[4], 6, 8))
    }

    @Test fun lacingEndsExactMultiplesAndContinuesPast255Segments() {
        val writer = OggOpusWriter(serial = 1)
        val stream = writer.header() + writer.packet(ByteArray(255) { if (it == 0) (19 shl 3).toByte() else 5 }) +
            writer.packet(ByteArray(255 * 255 + 3) { if (it == 0) (19 shl 3).toByte() else 7 }) + writer.finish()
        val pages = pages(stream)
        assertEquals(6, pages.size)
        assertEquals(listOf(255, 0), (0 until 2).map { pages[2][27 + it].toInt() and 255 })
        assertEquals(255, pages[3][26].toInt() and 255)
        assertEquals(1, pages[4][5].toInt() and 1)
        assertEquals(-1L, number(pages[3], 6, 8)) // incomplete packet granule = all bits one
        assertEquals(1920L, number(pages[4], 6, 8))
        pages.forEach { assertEquals(crc(it), number(it, 22, 4)) }
    }
}
