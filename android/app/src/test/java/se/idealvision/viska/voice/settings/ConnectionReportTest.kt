package se.idealvision.viska.voice.settings

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import org.junit.Assert.*
import org.junit.Test
import se.idealvision.viska.voice.net.HealthChecker
import se.idealvision.viska.voice.net.HealthResult
import se.idealvision.viska.voice.net.ServerConfig

class ConnectionReportTest {
    @Test fun proofreadMessages() {
        assertEquals(UiText.Res(R.string.host_can_proofread), proofreadLine(HealthResult(true, 1, proofread = true)))
        val expected = mapOf(
            "disabled" to R.string.proofread_disabled,
            "no_api_key" to R.string.proofread_no_key,
            "keyring_locked" to R.string.proofread_locked,
            "keyring_timeout" to R.string.proofread_locked,
            "ollama_unreachable" to R.string.proofread_unavailable,
            "unreachable" to R.string.proofread_unavailable,
        )
        expected.forEach { (reason, id) ->
            val result = HealthResult(true, 1, proofread = false, proofreadReason = reason)
            val line = UiText.Res(id)
            assertEquals(line, proofreadLine(result))
            assertTrue((formatHealth(ServerConfig("X", "https://x"), result) as UiText.Res).args
                .any { it == UiText.Res(R.string.health_proofread_suffix, listOf(line)) })
        }
        assertEquals(UiText.Res(R.string.proofread_disabled), proofreadLine(HealthResult(true, 1, proofread = false)))
        assertNull(proofreadLine(HealthResult(true, 1)))
        assertEquals("keyring_locked", HealthChecker.parse("""{"status":"ok","proofread":false,"proofread_reason":"keyring_locked"}""", 1).proofreadReason)
    }

}
