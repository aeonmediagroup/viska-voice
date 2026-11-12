package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlin.math.abs

/** Pure helpers for the silence/max-length settings and the host's 600 s protocol limit. */
object DictationLimits {
    const val BYTES_PER_SECOND = 32_000L // PCM16, 16 kHz, mono
    /** The host rejects audio longer than this with `too_long`. */
    const val HOST_LIMIT_SECONDS = 600.0
    /** We stop half a second early so that we never send exactly 600 s. */
    const val SAFE_LIMIT_SECONDS = 599.5

    /** Options for "Stoppa efter tystnad" in seconds; 0 = off. */
    val SILENCE_OPTIONS = listOf(0, 2, 3, 5, 10, 20, 30)
    const val DEFAULT_SILENCE_SECONDS = 2
    /** Options for "Maxlängd för en diktering" in minutes. */
    val MAX_MINUTES_OPTIONS = listOf(1, 2, 5, 10)
    const val DEFAULT_MAX_MINUTES = 10
    /** The remaining time is shown during the last this many seconds. */
    const val WARN_SECONDS = 30

    /** Maps a stored value (older versions used a 0..5 s slider) to the nearest option; 0 stays off. */
    fun snapSilence(v: Float): Int =
        if (v <= 0f) 0 else SILENCE_OPTIONS.filter { it > 0 }.minByOrNull { abs(it - v) } ?: DEFAULT_SILENCE_SECONDS

    fun snapMaxMinutes(v: Int): Int = MAX_MINUTES_OPTIONS.minByOrNull { abs(it - v) } ?: DEFAULT_MAX_MINUTES

    /** Byte budget for one utterance: [maxSeconds], but never more than [SAFE_LIMIT_SECONDS]. */
    fun maxBytes(maxSeconds: Double): Long =
        (minOf(maxSeconds, SAFE_LIMIT_SECONDS) * BYTES_PER_SECOND).toLong() and 1L.inv() // keep whole samples

    fun remainingMs(audioMs: Long, maxMs: Long): Long = (maxMs - audioMs).coerceAtLeast(0)

    /** Remaining seconds (rounded up) while inside the warning window, else null. */
    fun warnSeconds(audioMs: Long, maxMs: Long): Int? {
        if (maxMs <= 0) return null
        val rem = remainingMs(audioMs, maxMs)
        val secs = ((rem + 999) / 1000).toInt()
        return secs.takeIf { it <= WARN_SECONDS }
    }

    /** "0:25 kvar" */
    fun formatRemaining(seconds: Int) = UiText.Res(R.string.remaining, listOf(seconds / 60, seconds % 60))

    fun formatClock(ms: Long): String {
        val s = ms / 1000
        return "%02d:%02d".format(s / 60, s % 60)
    }

    /** Ongoing-notification title while recording. */
    fun recordingTitle(audioMs: Long, maxMs: Long): UiText {
        val clock = formatClock(audioMs)
        val warn = warnSeconds(audioMs, maxMs) ?: return UiText.Res(R.string.recording_title, listOf(clock))
        return UiText.Res(R.string.recording_title_remaining, listOf(clock, formatRemaining(warn)))
    }
}

/** Phone-call detection from AudioManager.getMode(). */
object CallGuard {
    private const val MODE_IN_CALL = 2 // AudioManager.MODE_IN_CALL
    private const val MODE_CALL_SCREENING = 4 // AudioManager.MODE_CALL_SCREENING
    fun isInCall(audioMode: Int) = audioMode == MODE_IN_CALL || audioMode == MODE_CALL_SCREENING
}
