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

    private fun resolve(
        prev: String? = null, hints: List<String> = emptyList(), last: String? = null,
        setting: String = "last", supported: List<String> = both, follow: Boolean = true,
    ) = LanguageResolver.resolve(prev, hints, last, setting, supported, follow)

    @Test fun keyboardSignalBeatsLastUsed() {
        assertEquals("en", resolve(prev = "en_US", hints = listOf("sv-SE"), last = "sv"))
        assertEquals("sv", resolve(prev = "sv", hints = listOf("en"), last = "en"))
        // unsupported previous IME language falls through to the hint
        assertEquals("en", resolve(prev = "de", hints = listOf("fr", "en-GB"), last = "sv"))
    }

    @Test fun futoCaseNullOrOwnSubtypeLandsOnLastUsed() {
        // FUTO keeps its language private: no previous subtype, no hint -> last used
        assertEquals("en", resolve(prev = null, last = "en"))
        // our own voice subtype (sv_SE, mode voice) must not count as a keyboard signal
        val own = LanguageResolver.usableSubtypeTag("sv_SE", "voice", isOwnSubtype = false)
        assertNull(own)
        assertEquals("en", resolve(prev = own, last = "en"))
        assertNull(LanguageResolver.usableSubtypeTag("sv_SE", "keyboard", isOwnSubtype = true))
        assertEquals("en_US", LanguageResolver.usableSubtypeTag("en_US", "keyboard", isOwnSubtype = false))
        assertNull(LanguageResolver.usableSubtypeTag("", "keyboard", isOwnSubtype = false))
    }

    @Test fun unsupportedSignalFallsThroughToLastUsed() {
        assertEquals("en", resolve(prev = "de", hints = listOf("fr"), last = "en"))
    }

    @Test fun noLastUsedFallsBackToSwedish() {
        assertEquals("sv", resolve())
        assertEquals("sv", resolve(last = "garbage"))
        // a remembered language that is no longer supported is not used
        assertEquals("sv", resolve(last = "en", supported = listOf("sv")))
    }

    @Test fun followOffIgnoresKeyboardButKeepsLastUsed() {
        assertEquals("en", resolve(prev = "sv", hints = listOf("sv"), last = "en", follow = false))
        assertEquals("sv", resolve(prev = "en_US", hints = listOf("en"), last = null, follow = false))
    }

    @Test fun fixedSettingsIgnoreLastUsed() {
        assertEquals("sv", resolve(last = "en", setting = "sv"))
        assertEquals("en", resolve(last = "sv", setting = "en"))
        assertEquals("auto", resolve(last = "sv", setting = "auto"))
        // ...but a keyboard signal still wins while following
        assertEquals("en", resolve(prev = "en_US", setting = "sv"))
        assertEquals("sv", resolve(setting = "bogus", last = "en"))
    }

    @Test fun supportedSettingRestrictsChoices() {
        assertEquals("sv", resolve(prev = "en_US", supported = listOf("sv")))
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
