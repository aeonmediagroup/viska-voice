package se.idealvision.viska.voice.settings

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import se.idealvision.viska.voice.net.Protocol

class BuiltInPromptsTest {
    private fun asset(lang: String) =
        JSONObject(java.io.File("src/main/assets/prompts/$lang.json").readText()).getString("intuitive")

    @Test fun currentStandardPromptsAreRecognisedWholeAndCut() {
        for (lang in listOf("sv", "en")) {
            val prompt = asset(lang)
            assertTrue(lang, BuiltInPrompts.isBuiltIn("\n  $prompt  \n"))
            assertTrue(lang, BuiltInPrompts.isBuiltIn(prompt.take(Protocol.LEGACY_MAX_PROMPT_CHARS)))
        }
    }

    @Test fun theListHoldsWellFormedHashes() {
        assertEquals(50, BuiltInPrompts.HASHES.size)
        assertTrue(BuiltInPrompts.HASHES.all { it.matches(Regex("[0-9a-f]{64}")) })
    }

    @Test fun ownPromptsAreNot() {
        assertFalse(BuiltInPrompts.isBuiltIn("Rätta bara stavningen."))
        assertFalse(BuiltInPrompts.isBuiltIn(asset("sv") + " Och skriv kort."))
        assertFalse(BuiltInPrompts.isBuiltIn(asset("sv").take(1000)))
    }

    @Test fun savedCopyOfAStandardPromptIsClearedWhenReadAndOwnPromptIsKept() {
        val values = HashMap<String, Any>()
        val prefs = ViskaPrefs(mapPreferences(values))
        prefs.proofreadPrompt = asset("sv")
        assertEquals(asset("sv").trim().length, (values["proofread_prompt"] as String).trim().length)
        assertEquals("", prefs.proofreadPrompt)
        assertFalse(values.containsKey("proofread_prompt"))
        assertEquals(null, prefs.sessionConfig().proofreadPrompt)
        prefs.proofreadPrompt = "Rätta bara stavningen."
        assertEquals("Rätta bara stavningen.", prefs.sessionConfig().proofreadPrompt)
    }
}
