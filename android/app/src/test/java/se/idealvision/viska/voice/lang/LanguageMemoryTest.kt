package se.idealvision.viska.voice.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageMemoryTest {
    private class MapStore(val m: MutableMap<String, String> = HashMap()) : StringStore {
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private val both = listOf("sv", "en")

    @Test fun freshInstallDefaultsToLastUsedAndSwedish() {
        val mem = LanguageMemory(MapStore())
        assertEquals("last", mem.setting)
        assertNull(mem.lastUsed)
        assertEquals("sv", mem.default(both))
    }

    @Test fun lastUsedSurvivesANewInstance() {
        val store = MapStore()
        LanguageMemory(store).remember("en")
        val again = LanguageMemory(store) // e.g. after the process was killed
        assertEquals("en", again.lastUsed)
        assertEquals("en", again.default(both))
        again.remember("sv")
        assertEquals("sv", LanguageMemory(store).default(both))
    }

    @Test fun onlyChipLanguagesAreRemembered() {
        val mem = LanguageMemory(MapStore())
        mem.remember("en")
        mem.remember("auto")
        mem.remember("de")
        assertEquals("en", mem.lastUsed)
    }

    @Test fun fixedSettingIgnoresLastUsedButStillRecordsIt() {
        val mem = LanguageMemory(MapStore())
        mem.setting = "sv"
        mem.remember("en")
        assertEquals("en", mem.lastUsed)
        assertEquals("sv", mem.default(both))
        mem.setting = "last"
        assertEquals("en", mem.default(both))
    }

    @Test fun migrationTurnsLegacySwedishIntoLast() {
        val store = MapStore(mutableMapOf("lang" to "sv"))
        val mem = LanguageMemory(store)
        assertEquals("last", mem.setting)
        // choosing "sv" explicitly after the migration is respected
        mem.setting = "sv"
        assertEquals("sv", LanguageMemory(store).setting)
    }

    @Test fun migrationKeepsDeliberateEnglishAndAuto() {
        assertEquals("en", LanguageMemory(MapStore(mutableMapOf("lang" to "en"))).setting)
        assertEquals("auto", LanguageMemory(MapStore(mutableMapOf("lang" to "auto"))).setting)
    }

    @Test fun garbageSettingFallsBackToLast() {
        assertEquals("last", LanguageMemory(MapStore(mutableMapOf("lang" to "xx", "lang_migrated_050" to "1"))).setting)
    }
}
