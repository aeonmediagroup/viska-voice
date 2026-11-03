package se.idealvision.viska.voice.settings

import org.junit.Assert.*
import org.junit.Test
import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.HealthResult
import se.idealvision.viska.voice.net.ServerConfig

class ConnectionReportTest {
    @Test fun proofreadMessages() {
        assertEquals("Värden kan korrekturläsa", proofreadLine(HealthResult(true, 1, proofread = true)))
        val expected = mapOf(
            "disabled" to "Korrekturen är avstängd på värden",
            "no_api_key" to "Värden saknar API-nyckel för korrekturen",
            "keyring_locked" to "Värdens nyckelring är låst, så korrekturen är avstängd",
            "keyring_timeout" to "Värdens nyckelring är låst, så korrekturen är avstängd",
            "ollama_unreachable" to "Värdens korrekturtjänst svarar inte",
            "unreachable" to "Värdens korrekturtjänst svarar inte",
        )
        expected.forEach { (reason, line) ->
            val result = HealthResult(true, 1, proofread = false, proofreadReason = reason)
            assertEquals(line, proofreadLine(result))
            assertTrue(formatHealth(ServerConfig("X", "https://x"), result).contains(line))
        }
        assertEquals("Korrekturen är avstängd på värden", proofreadLine(HealthResult(true, 1, proofread = false)))
        assertNull(proofreadLine(HealthResult(true, 1)))
        assertEquals("keyring_locked", HealthChecker.parse("""{"status":"ok","proofread":false,"proofread_reason":"keyring_locked"}""", 1).proofreadReason)
    }
}
