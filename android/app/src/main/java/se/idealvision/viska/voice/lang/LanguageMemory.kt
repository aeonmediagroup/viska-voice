package se.idealvision.viska.voice.lang

/** Minimal string key/value store so the language settings are testable without Android. */
interface StringStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

/**
 * Persisted language state: the "Language" setting (last/sv/en/auto) and the language used last time.
 *
 * Migration: before 0.5.0 the setting was "sv" unless the user changed it, and "sv" was also the
 * default, so a stored "sv" is indistinguishable from "never touched". It is migrated once to
 * "last" (which starts as Swedish, so nothing changes until the chip is used). Stored "en"/"auto"
 * were deliberate choices and are kept. Unknown values fall back to "last".
 */
class LanguageMemory(private val store: StringStore) {
    var setting: String
        get() {
            migrateOnce()
            val v = store.get(K_LANG)
            return if (v != null && v in LanguageResolver.SETTINGS) v else LanguageResolver.SETTING_LAST
        }
        set(v) { migrateOnce(); store.put(K_LANG, v) }

    /** Language of the last dictation ("sv"/"en"), or null when none has been used yet. */
    val lastUsed: String? get() = store.get(K_LAST)?.takeIf { it in LanguageResolver.ALL }

    /** Remembers [lang] if it is a chip language (sv/en); "auto" and other tags are ignored. */
    fun remember(lang: String) {
        if (lang in LanguageResolver.ALL) store.put(K_LAST, lang)
    }

    /** Steps 2-3 of the precedence, for callers with no keyboard signal. */
    fun default(supported: List<String>): String = LanguageResolver.defaultLanguage(lastUsed, setting, supported)

    private fun migrateOnce() {
        if (store.get(K_MIGRATED) != null) return
        if (store.get(K_LANG) == "sv") store.remove(K_LANG)
        store.put(K_MIGRATED, "1")
    }

    companion object {
        const val K_LANG = "lang"
        const val K_LAST = "last_language"
        const val K_MIGRATED = "lang_migrated_050"
    }
}
