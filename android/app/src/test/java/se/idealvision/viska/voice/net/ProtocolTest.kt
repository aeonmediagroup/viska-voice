package se.idealvision.viska.voice.net

import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test fun encodeStart() {
        val s = Protocol.encodeStart("sv", ProofreadMode.OFF)
        assertEquals("""{"type":"start","lang":"sv","proofread":"off","sample_rate":16000}""", s)
        assertTrue(Protocol.encodeStart("en", ProofreadMode.INTUITIVE).contains(""""proofread":"intuitive""""))
    }

    @Test fun encodeStartProgressive() {
        assertEquals(
            """{"type":"start","lang":"sv","proofread":"off","sample_rate":16000,"progressive":true}""",
            Protocol.encodeStart("sv", ProofreadMode.OFF, progressive = true),
        )
        assertEquals(Protocol.encodeStart("sv", ProofreadMode.OFF),
            Protocol.encodeStart("sv", ProofreadMode.OFF, progressive = false))
    }

    @Test fun decodeProgressiveMessages() {
        assertEquals(ServerMessage.Ready(progressive = true), Protocol.decode("""{"type":"ready","progressive":true}"""))
        assertEquals(ServerMessage.Partial(2, "Hej på dig"),
            Protocol.decode("""{"type":"partial","seq":2,"text":"Hej på dig"}"""))
        assertTrue(Protocol.decode("""{"type":"partial","text":"saknar seq"}""") is ServerMessage.Unknown)
    }

    @Test fun encodeStartPrompt() {
        val s = Protocol.encodeStart("sv", ProofreadMode.INTUITIVE, prompt = "  Skriv kort.  ")
        assertTrue(s.endsWith(""","prompt":"Skriv kort."}"""))
        assertFalse(Protocol.encodeStart("sv", ProofreadMode.INTUITIVE, prompt = "   ").contains("prompt"))
        assertFalse(Protocol.encodeStart("sv", ProofreadMode.INTUITIVE, prompt = null).contains("prompt"))
        // Over the server's limit the prompt is left out, never cut.
        fun start(prompt: String, limit: Int) =
            Protocol.encodeStart("sv", ProofreadMode.INTUITIVE, prompt = prompt, maxPromptChars = limit)
        assertTrue(Protocol.encodeStart("sv", ProofreadMode.INTUITIVE, prompt = "x".repeat(4000)).contains("prompt"))
        assertFalse(Protocol.encodeStart("sv", ProofreadMode.INTUITIVE, prompt = "x".repeat(4001)).contains("prompt"))
        assertTrue(start("x".repeat(16_000), 16_000).contains("x".repeat(16_000) + "\""))
        assertFalse(start("x".repeat(16_001), 100_000).contains("prompt"))
        assertFalse(start("x".repeat(101), 100).contains("prompt"))
        // Characters are counted as the server counts them (code points).
        assertTrue(start("\uD83D\uDE00".repeat(100), 100).contains("prompt"))
        // A message over 32768 bytes is refused by the server: the prompt stays home.
        val wide = start("€".repeat(11_000), 16_000)
        assertFalse(wide.contains("prompt"))
        assertTrue(start("å".repeat(16_000), 16_000).toByteArray().size <= Protocol.MAX_TEXT_MESSAGE_BYTES)
    }

    @Test fun encodeEndCancel() {
        assertEquals("""{"type":"end"}""", Protocol.encodeEnd())
        assertEquals("""{"type":"cancel"}""", Protocol.encodeCancel())
        assertEquals("""{"type":"end","proofread":"intuitive"}""", Protocol.encodeEnd(ProofreadMode.INTUITIVE))
    }

    @Test fun encodeEndWithLang() {
        assertEquals("""{"type":"end","lang":"en"}""", Protocol.encodeEnd(lang = "en"))
        assertEquals(
            """{"type":"end","proofread":"off","lang":"sv"}""",
            Protocol.encodeEnd(ProofreadMode.OFF, "sv"),
        )
    }

    @Test fun decodeReady() = assertEquals(ServerMessage.Ready(), Protocol.decode("""{"type":"ready"}"""))

    @Test fun decodeHostLimit() {
        assertEquals(ServerMessage.Ready(120.0), Protocol.decode("""{"type":"ready","max_audio_seconds":120}"""))
        assertEquals(120.0, (Protocol.decode("""{"type":"error","code":"too_long","max_audio_seconds":120}""") as ServerMessage.Error).maxAudioSeconds)
        assertNull((Protocol.decode("""{"type":"ready"} """) as ServerMessage.Ready).maxAudioSeconds)
    }

    @Test fun decodeFullResult() {
        val m = Protocol.decode(
            """{"type":"result","raw":"hej pa dig","text":"Hej på dig.","proofread_applied":true,"warning":null,
            "audio_ms":1234,"timings":{"asr_ms":210,"proof_ms":640,"total_ms":870}}"""
        ) as ServerMessage.Result
        with(m.result) {
            assertEquals("hej pa dig", raw); assertEquals("Hej på dig.", text)
            assertTrue(proofreadApplied); assertNull(warning); assertEquals(1234L, audioMs)
            assertEquals(Timings(210, 640, 870), timings)
        }
    }

    @Test fun decodeResultWarningVariants() {
        for (w in listOf("proofread_failed", "proofread_timeout", "proofread_unavailable")) {
            val m = Protocol.decode(
                """{"type":"result","raw":"a","text":"a","proofread_applied":false,"warning":"$w","audio_ms":500,"timings":{"asr_ms":1,"proof_ms":null,"total_ms":2}}"""
            ) as ServerMessage.Result
            assertFalse(m.result.proofreadApplied); assertEquals(w, m.result.warning)
            assertNull(m.result.timings!!.proofMs)
        }
    }

    @Test fun decodeEmptyResult() {
        val m = Protocol.decode("""{"type":"result","raw":"","text":"","proofread_applied":false,"warning":null,"audio_ms":100}""") as ServerMessage.Result
        assertEquals("", m.result.text); assertNull(m.result.timings)
    }

    @Test fun decodeAllErrorCodes() {
        for (c in listOf("bad_request", "empty_audio", "too_long", "not_ready", "internal")) {
            val m = Protocol.decode("""{"type":"error","code":"$c","message":"boom"}""") as ServerMessage.Error
            assertEquals(c, m.code); assertEquals("boom", m.message)
        }
    }

    @Test fun decodeGarbage() {
        assertTrue(Protocol.decode("not json") is ServerMessage.Unknown)
        assertTrue(Protocol.decode("[1]") is ServerMessage.Unknown)
        assertTrue(Protocol.decode("""{"type":"weird"}""") is ServerMessage.Unknown)
    }

    @Test fun urls() {
        assertEquals("wss://h.ts.net/v1/dictate", Protocol.dictateUrl("wss://h.ts.net"))
        assertEquals("wss://h.ts.net/v1/dictate", Protocol.dictateUrl(" wss://h.ts.net/ "))
        assertEquals("wss://h.ts.net/v1/dictate", Protocol.dictateUrl("https://h.ts.net"))
        assertEquals("wss://h.ts.net/v1/dictate", Protocol.dictateUrl("h.ts.net"))
        assertEquals("wss://h.ts.net/v1/dictate", Protocol.dictateUrl("wss://h.ts.net/v1/dictate"))
        assertEquals("ws://10.0.0.1:8765/v1/dictate", Protocol.dictateUrl("ws://10.0.0.1:8765"))
        assertEquals("https://h.ts.net/health", Protocol.healthUrl("wss://h.ts.net/"))
        assertEquals("http://10.0.0.1:8765/health", Protocol.healthUrl("ws://10.0.0.1:8765/v1/dictate"))
        assertNull(Protocol.dictateUrl("  "))
    }
    @Test fun displayUrls() {
        val cases = mapOf(
            "min.ts.net" to "https://min.ts.net",
            "gpu.lan:8443" to "https://gpu.lan:8443",
            "  Https://Gpu.example/  " to "https://Gpu.example",
            "HTTPS://A.b:8443/" to "https://A.b:8443",
            "wss://x" to "https://x",
            "https://x/v1/dictate" to "https://x",
            "https://x/health" to "https://x",
        )
        cases.forEach { (raw, expected) -> assertEquals(expected, Protocol.displayUrl(raw)) }
        listOf("ftp://x", "", "https://", "ftp:", "https:/", "gpu:abc", "http://x", "ws://x:8080").forEach { assertNull(Protocol.displayUrl(it)) }
        assertEquals("wss://min.ts.net/v1/dictate", Protocol.dictateUrl("min.ts.net"))
        assertEquals("https://min.ts.net/health", Protocol.healthUrl("min.ts.net"))
    }
}
