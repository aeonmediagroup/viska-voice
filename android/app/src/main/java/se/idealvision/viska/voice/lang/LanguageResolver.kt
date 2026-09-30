package se.idealvision.viska.voice.lang

/**
 * Pure language selection logic (no Android types) so it can be unit tested on the JVM.
 * Languages are primary subtags such as "sv" or "en"; "auto" is only ever a default.
 */
object LanguageResolver {
    val ALL = listOf("sv", "en")
    const val DEFAULT_SETTING = "sv,en"

    /** Primary subtag of a BCP-47 / Java locale tag ("sv_SE", "en-GB"), lowercase, or null. */
    fun primary(tag: String?): String? {
        val p = tag?.trim()?.split('_', '-')?.firstOrNull()?.lowercase()
        return p?.takeIf { it.length in 2..3 && it.all(Char::isLetter) }
    }

    /** [tag] mapped to one of [supported], or null when unsupported/unknown. */
    fun normalize(tag: String?, supported: List<String>): String? = primary(tag)?.takeIf { it in supported }

    /** Parses the "languages that follow the keyboard" setting; invalid or empty gives sv,en. */
    fun parseSupported(setting: String?): List<String> {
        val l = setting.orEmpty().split(',').map { it.trim().lowercase() }.filter { it in ALL }.distinct()
        return l.ifEmpty { ALL }
    }

    /** Setting value: start every dictation in the language used last time (default). */
    const val SETTING_LAST = "last"
    /** Language used when nothing else is known. */
    const val FALLBACK = "sv"
    val SETTINGS = listOf(SETTING_LAST, "sv", "en", "auto")

    /**
     * Precedence:
     *  1. a reliable keyboard signal (previous IME subtype, then the first matching EditorInfo hint
     *     locale), but only when it maps to a supported language and [follow] is on;
     *  2. [lastUsed], the language of the previous dictation, when [languageSetting] is [SETTING_LAST];
     *  3. the default language: [languageSetting] itself ("sv", "en" or "auto"), or [FALLBACK] when
     *     the setting is "last" and nothing has been used yet.
     * FUTO Keyboard keeps its language private, so with FUTO step 1 yields null and step 2 decides.
     */
    fun resolve(
        previousImeTag: String?,
        hintTags: List<String>,
        lastUsed: String?,
        languageSetting: String,
        supported: List<String>,
        follow: Boolean,
    ): String {
        if (follow) {
            normalize(previousImeTag, supported)?.let { return it }
            hintTags.firstNotNullOfOrNull { normalize(it, supported) }?.let { return it }
        }
        return defaultLanguage(lastUsed, languageSetting, supported)
    }

    /** Steps 2 and 3 of [resolve]; also used where no keyboard is involved (recogniser service). */
    fun defaultLanguage(lastUsed: String?, languageSetting: String, supported: List<String>): String =
        if (languageSetting == SETTING_LAST) normalize(lastUsed, supported) ?: FALLBACK
        else if (languageSetting in ALL || languageSetting == "auto") languageSetting
        else FALLBACK

    /**
     * Language tag of the previous IME's subtype, or null when it cannot be trusted: our own voice
     * subtype (mode "voice", or equal to our current subtype) says nothing about the keyboard language.
     */
    fun usableSubtypeTag(tag: String?, mode: String?, isOwnSubtype: Boolean): String? =
        if (mode == "voice" || isOwnSubtype) null else tag?.takeIf { it.isNotBlank() }

    /** Next supported language after [current] (cycles); [current] itself if there is no choice. */
    fun toggle(current: String, supported: List<String>): String {
        if (supported.size < 2) return current
        val i = supported.indexOf(current)
        return supported[(i + 1) % supported.size]
    }

    /** RecognizerIntent.EXTRA_LANGUAGE: any 2-3 letter primary tag is passed on, otherwise null. */
    fun fromExtra(extra: String?): String? = primary(extra)
}
