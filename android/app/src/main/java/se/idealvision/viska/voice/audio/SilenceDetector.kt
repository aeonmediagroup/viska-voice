package se.idealvision.viska.voice.audio

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Energy (RMS) based voice activity detector with adaptive noise floor.
 * Feed it consecutive PCM16 frames; [onFrame] returns true once speech has been heard and then
 * [silenceMs] of silence follows. silenceMs == 0 disables auto-stop (level is still computed).
 */
class SilenceDetector(
    private val silenceMs: Long,
    private val frameMs: Long = 100,
    private val minSpeechRms: Double = 300.0,
    private val speechFactor: Double = 3.0,
) {
    var noiseFloor: Double = 100.0
        private set
    var speechDetected = false
        private set
    private var silentMs = 0L
    private var calibrationFrames = 0

    /** RMS (0..32767) of the last frame. */
    var lastRms = 0.0
        private set

    fun onFrame(pcm: ByteArray, length: Int = pcm.size): Boolean {
        val rms = rms(pcm, length)
        lastRms = rms

        if (calibrationFrames < 3) {
            // first 300 ms: assume background, seed the floor
            noiseFloor = if (calibrationFrames == 0) max(rms, 20.0) else 0.5 * noiseFloor + 0.5 * max(rms, 20.0)
            calibrationFrames++
            return false
        }

        val threshold = max(minSpeechRms, noiseFloor * speechFactor)
        val isSpeech = rms >= threshold
        if (isSpeech) {
            speechDetected = true
            silentMs = 0
        } else {
            // adapt floor downwards fast, upwards slowly, only from non-speech frames
            noiseFloor = if (rms < noiseFloor) 0.8 * noiseFloor + 0.2 * rms else 0.98 * noiseFloor + 0.02 * rms
            noiseFloor = max(noiseFloor, 20.0)
            if (speechDetected) silentMs += frameMs
        }
        return silenceMs > 0 && speechDetected && silentMs >= silenceMs
    }

    companion object {
        fun rms(pcm: ByteArray, length: Int = pcm.size): Double {
            val n = length / 2
            if (n == 0) return 0.0
            var sum = 0.0
            for (i in 0 until n) {
                val s = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort().toInt()
                sum += s.toDouble() * s
            }
            return sqrt(sum / n)
        }

        /** Maps RMS to a 0..1 meter value (log scale). */
        fun level(rms: Double): Float {
            if (rms <= 1.0) return 0f
            val db = 20 * Math.log10(rms / 32768.0) // -90..0
            return ((db + 60) / 60).coerceIn(0.0, 1.0).toFloat()
        }
    }
}
