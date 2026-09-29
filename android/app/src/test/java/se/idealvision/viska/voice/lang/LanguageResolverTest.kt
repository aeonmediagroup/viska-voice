package se.idealvision.viska.voice.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageResolverTest {
    private val both = listOf("sv", "en")

    @Test fun mapping() {
        assertEquals("sv", LanguageResolver.normalize("sv_SE", both))
        assertEquals("sv", LanguageResolver.normalize("sv", both))
        assertEquals("en", LanguageResolver.normalize("en_US", both))
        assertEquals("en", LanguageResolver.normalize("en-GB", both))
        assertNull(LanguageResolver.normalize("de", both))
        assertNull(LanguageResolver.normalize(null, both))
        assertNull(LanguageResolver.normalize("", both))
        assertNull(LanguageResolver.normalize("en", listOf("sv")))
    }

    @Test fun deFallsBackToDefault() {
        assertEquals("sv", LanguageResolver.resolve("de", listOf("fr"), "sv", both, true))
        assertEquals("sv", LanguageResolver.resolve(null, emptyList(), "sv", both, true))
    }

    @Test fun precedence() {
        assertEquals("en", LanguageResolver.resolve("en_US", listOf("sv-SE"), "sv", both, true))
        assertEquals("sv", LanguageResolver.resolve("sv", listOf("en"), "en", both, true))
        // unsupported previous IME language falls through to the hint
        assertEquals("en", LanguageResolver.resolve("de", listOf("fr", "en-GB"), "sv", both, true))
        // no signals: default
        assertEquals("en", LanguageResolver.resolve(null, emptyList(), "en", both, true))
    }

    @Test fun followOffAlwaysDefault() {
        assertEquals("sv", LanguageResolver.resolve("en_US", listOf("en"), "sv", both, false))
    }

    @Test fun supportedSettingRestrictsChoices() {
        assertEquals("sv", LanguageResolver.resolve("en_US", emptyList(), "sv", listOf("sv"), true))
    }

    @Test fun parseSupported() {
        assertEquals(both, LanguageResolver.parseSupported(null))
        assertEquals(both, LanguageResolver.parseSupported("xx, "))
        assertEquals(listOf("en"), LanguageResolver.parseSupported(" EN,de,en"))
    }

    @Test fun toggleAndExtra() {
        assertEquals("en", LanguageResolver.toggle("sv", both))
        assertEquals("sv", LanguageResolver.toggle("en", both))
        assertEquals("sv", LanguageResolver.toggle("sv", listOf("sv")))
        assertEquals("de", LanguageResolver.fromExtra("de-DE"))
        assertNull(LanguageResolver.fromExtra(null))
    }
}
