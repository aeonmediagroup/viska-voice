package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationLimitsTest {
    @Test fun maxBytesNeverReaches600Seconds() {
        assertEquals(19_184_000L, DictationLimits.maxBytes(600.0))
        assertEquals(19_184_000L, DictationLimits.maxBytes(3600.0))
        assertTrue(DictationLimits.maxBytes(600.0) < 600 * DictationLimits.BYTES_PER_SECOND)
        assertEquals(1_920_000L, DictationLimits.maxBytes(60.0))
        assertEquals(0L, DictationLimits.maxBytes(600.0) % 2)
    }

    @Test fun snapsOldSliderValues() {
        assertEquals(0, DictationLimits.snapSilence(0f))
        assertEquals(2, DictationLimits.snapSilence(2.0f))
        assertEquals(2, DictationLimits.snapSilence(0.5f))
        assertEquals(3, DictationLimits.snapSilence(3.4f))
        assertEquals(5, DictationLimits.snapSilence(4.6f))
        assertEquals(30, DictationLimits.snapSilence(99f))
        assertEquals(10, DictationLimits.snapMaxMinutes(10))
        assertEquals(5, DictationLimits.snapMaxMinutes(4))
        assertEquals(10, DictationLimits.snapMaxMinutes(60))
    }

    @Test fun remainingShownOnlyInLast30Seconds() {
        val max = 600_000L
        assertNull(DictationLimits.warnSeconds(0, max))
        assertNull(DictationLimits.warnSeconds(569_000, max))
        assertEquals(30, DictationLimits.warnSeconds(570_000, max))
        assertEquals(25, DictationLimits.warnSeconds(575_000, max))
        assertEquals(25, DictationLimits.warnSeconds(575_100, max)) // rounds up
        assertEquals(0, DictationLimits.warnSeconds(600_000, max))
        assertNull(DictationLimits.warnSeconds(1000, 0))
    }

    @Test fun texts() {
        assertEquals(UiText.Res(R.string.remaining, listOf(0, 25)), DictationLimits.formatRemaining(25))
        assertEquals(UiText.Res(R.string.recording_title, listOf("00:42")), DictationLimits.recordingTitle(42_500, 600_000))
        assertEquals(UiText.Res(R.string.recording_title_remaining, listOf("09:35", UiText.Res(R.string.remaining, listOf(0, 25)))), DictationLimits.recordingTitle(575_000, 600_000))
    }

    @Test fun callModes() {
        assertTrue(CallGuard.isInCall(2)) // MODE_IN_CALL
        assertEquals(false, CallGuard.isInCall(0)) // MODE_NORMAL
        assertEquals(false, CallGuard.isInCall(3)) // MODE_IN_COMMUNICATION (VoIP) is not a phone call
    }
}
