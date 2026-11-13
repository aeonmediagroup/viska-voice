package se.idealvision.viska.voice.audio

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/** RFC 7845 stream writer; one packet per page avoids continued-packet ambiguity. */
class OggOpusWriter(private val preSkip: Int = 312, private val serial: Int = SecureRandom().nextInt()) {
    private var sequence = 0
    private var granule = 0L
    private var started = false
    private var finished = false

    fun header(): ByteArray {
        check(!started)
        started = true
        val head = ByteArrayOutputStream().apply {
            write("OpusHead".toByteArray(Charsets.US_ASCII))
            write(1); write(1)
            little(preSkip, 2); little(16000, 4); little(0, 2); write(0)
        }.toByteArray()
        val tags = ByteArrayOutputStream().apply {
            write("OpusTags".toByteArray(Charsets.US_ASCII))
            val vendor = "Viska Voice".toByteArray(Charsets.US_ASCII)
            little(vendor.size, 4); write(vendor); little(0, 4)
        }.toByteArray()
        return page(head, 2, 0) + page(tags, 0, 0)
    }

    fun packet(data: ByteArray): ByteArray {
        check(started && !finished && data.isNotEmpty())
        granule += samples(data)
        return page(data, 0, granule)
    }

    fun finish(): ByteArray {
        check(started && !finished)
        finished = true
        return page(ByteArray(0), 4, granule)
    }

    private fun page(packet: ByteArray, flags: Int, position: Long): ByteArray {
        // A packet longer than one page uses 255 lacing slots on each intermediate page.
        val out = ByteArrayOutputStream()
        var offset = 0
        var remaining = packet.size
        var continued = false
        do {
            val segments = ArrayList<Int>(255)
            while (remaining >= 255 && segments.size < 255) {
                segments.add(255); remaining -= 255
            }
            val complete = segments.size < 255
            if (complete) segments.add(remaining)
            val payloadSize = segments.sum()
            val page = ByteArray(27 + segments.size + payloadSize)
            "OggS".toByteArray(Charsets.US_ASCII).copyInto(page)
            page[4] = 0
            page[5] = ((if (continued) 1 else 0) or (if (offset == 0) flags and 2 else 0) or
                (if (complete) flags and 4 else 0)).toByte()
            put(page, 6, if (complete) position else -1L, 8)
            put(page, 14, serial.toLong(), 4)
            put(page, 18, sequence++.toLong(), 4)
            page[26] = segments.size.toByte()
            segments.forEachIndexed { index, size -> page[27 + index] = size.toByte() }
            packet.copyInto(page, 27 + segments.size, offset, offset + payloadSize)
            val crc = crc(page)
            put(page, 22, crc.toLong(), 4)
            out.write(page)
            offset += payloadSize
            continued = !complete
        } while (!complete)
        return out.toByteArray()
    }

    companion object {
        /** RFC 6716 section 3.1: TOC configuration and frame-count code. */
        fun samples(packet: ByteArray): Long {
            require(packet.isNotEmpty())
            val toc = packet[0].toInt() and 255
            val config = toc ushr 3
            val frameSamples = when {
                config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3]
                config < 16 -> if (config and 1 == 0) 480 else 960
                else -> intArrayOf(120, 240, 480, 960)[config and 3]
            }
            val frames = when (toc and 3) {
                0 -> 1
                1, 2 -> 2
                else -> { require(packet.size >= 2); packet[1].toInt() and 63 }
            }
            require(frames in 1..48 && frameSamples * frames <= 5760)
            return (frameSamples * frames).toLong()
        }

        private fun crc(bytes: ByteArray): Int {
            var value = 0
            for (b in bytes) {
                value = value xor ((b.toInt() and 255) shl 24)
                repeat(8) { value = if (value < 0) (value shl 1) xor 0x04C11DB7 else value shl 1 }
            }
            return value
        }

        private fun put(bytes: ByteArray, start: Int, value: Long, count: Int) {
            repeat(count) { bytes[start + it] = (value ushr (it * 8)).toByte() }
        }
    }
}

private fun ByteArrayOutputStream.little(value: Int, count: Int) {
    repeat(count) { write(value ushr (it * 8) and 255) }
}
