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

    @Test fun healthPromptLimitDefaultsToTheOlderOne() {
        fun limit(extra: String) = HealthChecker.parse("""{"status":"ok"$extra}""", 1).maxPromptChars
        assertEquals(16_000, limit(""","max_prompt_chars":16000"""))
        for (extra in listOf("", ""","max_prompt_chars":0""", ""","max_prompt_chars":"16000"""", ""","max_prompt_chars":true""")) {
            assertEquals(extra, Protocol.LEGACY_MAX_PROMPT_CHARS, limit(extra))
        }
    }
}
