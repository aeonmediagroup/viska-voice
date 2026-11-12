package se.idealvision.viska.voice.net

import org.junit.Assert.*
import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import org.junit.Test

class ModelsTest {
    private val body = """{"models":[{"id":"kb-whisper-large-ct2","languages":["sv"],"loaded":true}],
        "loaded":["kb-whisper-large-ct2"],"host_models":{"sv":"kb-whisper-large-ct2"},
        "effective":{"sv":"kb-whisper-large-ct2","en":"whisper-large-v3-turbo-ct2","auto":"kb-whisper-large-ct2"}}"""

    @Test fun parsesEffectiveAndLoaded() {
        val info = (HealthChecker.parseModels(body) as ModelsResult.Ok).info
        assertEquals("kb-whisper-large-ct2", info.effective["sv"])
        assertEquals("whisper-large-v3-turbo-ct2", info.effective["en"])
        assertEquals(listOf("kb-whisper-large-ct2"), info.loaded)
    }

    @Test fun tolerantOfMissingFieldsAndBadJson() {
        assertEquals(ModelsInfo(emptyMap(), emptyList()), (HealthChecker.parseModels("{}") as ModelsResult.Ok).info)
        assertEquals(ModelsResult.Failed(UiText.Res(R.string.invalid_response)), HealthChecker.parseModels("nope"))
    }

    @Test fun modelsUrl() {
        assertEquals("https://h.ts.net/v1/models", Protocol.modelsUrl("wss://h.ts.net/"))
        assertEquals("http://10.0.0.1:8765/v1/models", Protocol.modelsUrl("ws://10.0.0.1:8765/v1/dictate"))
    }

    @Test fun startCarriesOptionalModel() {
        assertTrue(Protocol.encodeStart("sv", ProofreadMode.OFF, model = "m1").contains(""""model":"m1""""))
        assertFalse(Protocol.encodeStart("sv", ProofreadMode.OFF).contains("model"))
    }
}
