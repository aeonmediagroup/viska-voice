package se.idealvision.viska.voice.local

import kotlin.math.sqrt

/** Frames are 16 kHz PCM16 mono; 20 ms energy windows, silence below -40 dBFS (RMS 0.01).
 * Keeps no more than 30 seconds in memory and returns non-overlapping slices. */
class LocalProgressiveSegmenter {
    data class Cut(val pcm: ShortArray, val resetPrompt: Boolean = false)
    private val samples = ArrayList<Short>(30 * 16000)
    private var silenceStart = -1
    private var checked = 0

    fun feed(frame: ShortArray): List<Cut> {
        samples.addAll(frame.asList())
        val cuts = ArrayList<Cut>()
        while (true) {
            val limit = (samples.size / 320) * 320
            var at = -1
            var reset = false
            while (checked < limit) {
                var power = 0.0
                for (i in checked until checked + 320) {
                    val v = samples[i] / 32768.0
                    power += v * v
                }
                val silent = sqrt(power / 320) < 0.01
                if (silent) {
                    if (silenceStart < 0) silenceStart = checked
                    val end = checked + 320
                    if (end >= 15 * 16000 && end - silenceStart >= 9600 &&
                        end - silenceStart >= 9600) {
                        at = end
                        reset = end - silenceStart >= 3 * 16000
                        checked = end
                        break
                    }
                } else silenceStart = -1
                checked += 320
            }
            if (at < 0 && samples.size >= 30 * 16000) at = 30 * 16000
            if (at < 0) break
            cuts.add(Cut(ShortArray(at) { samples[it] }, reset))
            samples.subList(0, at).clear()
            checked = (checked - at).coerceAtLeast(0)
            silenceStart = if (silenceStart < 0 || silenceStart < at) -1 else silenceStart - at
        }
        return cuts
    }
    fun tail(): ShortArray = ShortArray(samples.size) { samples[it] }.also { samples.clear(); checked = 0; silenceStart = -1 }
}
