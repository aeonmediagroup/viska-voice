package se.idealvision.viska.voice.audio

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sin

class SilenceDetectorTest {
    private fun frame(amp: Int, n: Int = 1600): ByteArray {
        val b = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (amp * sin(i * 0.3)).toInt().toShort().toInt()
            b[2 * i] = (v and 0xFF).toByte(); b[2 * i + 1] = (v shr 8).toByte()
        }
        return b
    }

    @Test fun rmsOfSilenceAndTone() {
        assertEquals(0.0, SilenceDetector.rms(ByteArray(3200)), 0.0)
        assertEquals(10000 / Math.sqrt(2.0), SilenceDetector.rms(frame(10000)), 100.0)
    }

    @Test fun stopsAfterSilenceFollowingSpeech() {
        val d = SilenceDetector(2000)
        repeat(5) { assertFalse(d.onFrame(frame(50))) }       // background
        repeat(10) { assertFalse(d.onFrame(frame(6000))) }    // speech
        assertTrue(d.speechDetected)
        repeat(19) { assertFalse(d.onFrame(frame(50))) }      // 1.9 s
        assertTrue(d.onFrame(frame(50)))                      // 2.0 s
    }

    @Test fun neverStopsWithoutSpeech() {
        val d = SilenceDetector(2000)
        repeat(100) { assertFalse(d.onFrame(frame(50))) }
        assertFalse(d.speechDetected)
    }

    @Test fun disabledWhenZero() {
        val d = SilenceDetector(0)
        repeat(5) { d.onFrame(frame(50)) }
        repeat(10) { d.onFrame(frame(6000)) }
        repeat(100) { assertFalse(d.onFrame(frame(50))) }
    }

    @Test fun speechResetsSilenceTimer() {
        val d = SilenceDetector(1000)
        repeat(5) { d.onFrame(frame(50)) }
        d.onFrame(frame(6000))
        repeat(9) { assertFalse(d.onFrame(frame(50))) }
        d.onFrame(frame(6000))
        repeat(9) { assertFalse(d.onFrame(frame(50))) }
        assertTrue(d.onFrame(frame(50)))
    }

    @Test fun adaptsToNoisyBackground() {
        val d = SilenceDetector(1000)
        repeat(30) { d.onFrame(frame(800)) } // steady noise, threshold rises above it
        assertFalse(d.speechDetected)
        assertTrue(d.noiseFloor > 400)
    }

    @Test fun levelMapping() {
        assertEquals(0f, SilenceDetector.level(0.0), 0f)
        assertTrue(SilenceDetector.level(20000.0) > 0.9f)
        assertTrue(SilenceDetector.level(100.0) < SilenceDetector.level(5000.0))
    }
}
