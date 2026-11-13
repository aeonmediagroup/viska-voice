package se.idealvision.viska.voice.net

import org.junit.Assert.*
import org.junit.Test

class OpusProtocolHealthTest {
    @Test fun healthFeaturesDefaultAndStringsOnly() {
        assertEquals(setOf("opus", "progressive"), HealthChecker.parse("""{"status":"ok","features":["opus",12,null,"progressive"]}""", 10).features)
        assertTrue(HealthChecker.parse("""{"status":"ok"}""", 10).features.isEmpty())
        assertTrue(HealthChecker.parse("""{"status":"ok","features":{}}""", 10).features.isEmpty())
    }
    @Test fun codecOnlyForOpus() {
        assertFalse(Protocol.encodeStart("sv", ProofreadMode.OFF).contains("codec"))
        assertFalse(Protocol.encodeStart("sv", ProofreadMode.OFF, codec = "pcm16").contains("codec"))
        assertTrue(Protocol.encodeStart("sv", ProofreadMode.OFF, codec = "opus").contains("\"codec\":\"opus\""))
    }
}
