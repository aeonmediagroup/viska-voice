package se.idealvision.viska.voice.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

interface AudioEncoder {
    val codec: String
    fun encode(pcm: ByteArray): ByteArray
    fun finish(): ByteArray
    fun release()
}

class PcmEncoder : AudioEncoder {
    override val codec = "pcm16"
    override fun encode(pcm: ByteArray) = pcm
    override fun finish() = ByteArray(0)
    override fun release() = Unit
}

object AudioEncoders {
    fun create(features: Set<String>): AudioEncoder {
        if ("opus" in features && Build.VERSION.SDK_INT >= 29) {
            try { return OggOpusEncoder() }
            catch (e: Exception) { Log.w("ViskaAudio", "Opus encoder unavailable: ${e.javaClass.simpleName}") }
        }
        return PcmEncoder()
    }
}

/** Synchronous Android Opus encoder, wrapped in an RFC 7845 Ogg stream. */
class OggOpusEncoder : AudioEncoder {
    override val codec = "opus"
    private val codecInstance: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var writer: OggOpusWriter? = null
    private var emitted = false
    private var ended = false
    private var released = false
    private var submittedSamples = 0L
    private var preSkip = 312

    init {
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 16000, 1)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 24000)
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            codecInstance = c
        } catch (e: Exception) { c.release(); throw e }
    }

    override fun encode(pcm: ByteArray): ByteArray {
        check(!ended && !released)
        require(pcm.size % 2 == 0)
        val result = ByteArrayOutputStream()
        var offset = 0
        while (offset < pcm.size) {
            val index = codecInstance.dequeueInputBuffer(10_000)
            if (index < 0) { drain(result, false); continue }
            val input = codecInstance.getInputBuffer(index) ?: error("No encoder input buffer")
            input.clear()
            val size = minOf(input.remaining() and 1.inv(), pcm.size - offset)
            check(size > 0)
            input.put(pcm, offset, size)
            codecInstance.queueInputBuffer(index, 0, size, submittedSamples * 1_000_000 / 16000, 0)
            submittedSamples += size / 2
            offset += size
            drain(result, false)
        }
        drain(result, false)
        return result.toByteArray()
    }

    override fun finish(): ByteArray {
        check(!ended && !released)
        ended = true
        val result = ByteArrayOutputStream()
        while (true) {
            val index = codecInstance.dequeueInputBuffer(10_000)
            if (index >= 0) {
                codecInstance.queueInputBuffer(index, 0, 0, submittedSamples * 1_000_000 / 16000, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(result, false)
        }
        drain(result, true)
        ensureHeader(result)
        result.write(writer!!.finish())
        return result.toByteArray()
    }

    private fun ensureHeader(out: ByteArrayOutputStream) {
        if (!emitted) {
            emitted = true
            writer = OggOpusWriter(preSkip)
            out.write(writer!!.header())
        }
    }

    private fun drain(out: ByteArrayOutputStream, untilEnd: Boolean) {
        var idle = 0
        while (true) {
            val index = codecInstance.dequeueOutputBuffer(info, if (untilEnd) 10_000L else 0L)
            when (index) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readFormat(codecInstance.outputFormat)
                MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!untilEnd) return
                    check(++idle < 500) { "Opus EOS timed out" }
                }
                else -> if (index >= 0) {
                    idle = 0
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (info.size > 0) {
                        val buffer = codecInstance.getOutputBuffer(index) ?: error("No encoder output buffer")
                        buffer.position(info.offset); buffer.limit(info.offset + info.size)
                        val packet = ByteArray(info.size); buffer.get(packet)
                        if (config) readCsd(packet)
                        else { ensureHeader(out); out.write(writer!!.packet(packet)) }
                    }
                    codecInstance.releaseOutputBuffer(index, false)
                    if (eos) return
                }
            }
        }
    }

    private fun readFormat(format: MediaFormat) {
        for (key in listOf("csd-0", "csd-1", "csd-2")) {
            if (format.containsKey(key)) format.getByteBuffer(key)?.let { buffer ->
                val copy = ByteArray(buffer.remaining()); buffer.duplicate().get(copy); readCsd(copy)
            }
        }
    }

    private fun readCsd(bytes: ByteArray) {
        if (emitted) return
        val marker = "AOPUSHDR".toByteArray(Charsets.US_ASCII)
        val at = bytes.indexOfMarker(marker)
        val head = if (at >= 0 && at + 16 <= bytes.size) {
            val size = ByteBuffer.wrap(bytes, at + 8, 8).order(ByteOrder.nativeOrder()).long
            if (size in 12..bytes.size.toLong() && at + 16 + size <= bytes.size &&
                bytes.copyOfRange(at + 16, at + 24).contentEquals("OpusHead".toByteArray(Charsets.US_ASCII))) at + 16 else -1
        } else if (bytes.startsWithMarker("OpusHead".toByteArray(Charsets.US_ASCII))) 0 else -1
        if (head >= 0 && head + 12 <= bytes.size && bytes.copyOfRange(head, head + 8).contentEquals("OpusHead".toByteArray(Charsets.US_ASCII))) {
            preSkip = (bytes[head + 10].toInt() and 255) or ((bytes[head + 11].toInt() and 255) shl 8)
            return
        }
        val delay = bytes.indexOfMarker("AOPUSDLY".toByteArray(Charsets.US_ASCII))
        if (delay >= 0 && delay + 24 <= bytes.size) {
            val length = ByteBuffer.wrap(bytes, delay + 8, 8).order(ByteOrder.nativeOrder()).long
            if (length == 8L) {
                val ns = ByteBuffer.wrap(bytes, delay + 16, 8).order(ByteOrder.nativeOrder()).long
                if (ns in 0..1_000_000_000) preSkip = (ns * 48000 / 1_000_000_000).toInt()
            }
        }
    }

    override fun release() {
        if (released) return
        released = true
        try { codecInstance.stop() } catch (_: IllegalStateException) {
            // An encoder can already be stopped by the platform after an error.
        } finally { codecInstance.release() }
    }
}

private fun ByteArray.indexOfMarker(marker: ByteArray): Int =
    (0..size - marker.size).firstOrNull { offset -> marker.indices.all { this[offset + it] == marker[it] } } ?: -1

private fun ByteArray.startsWithMarker(marker: ByteArray) = indexOfMarker(marker) == 0
