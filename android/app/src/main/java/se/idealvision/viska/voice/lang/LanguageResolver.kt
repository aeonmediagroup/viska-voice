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

    /**
     * Precedence: (a) previous IME subtype, (b) first matching EditorInfo hint locale, (c) [defaultLang].
     * With [follow] off, always [defaultLang].
     */
    fun resolve(
        previousImeTag: String?,
        hintTags: List<String>,
        defaultLang: String,
        supported: List<String>,
        follow: Boolean,
    ): String {
        if (!follow) return defaultLang
        normalize(previousImeTag, supported)?.let { return it }
        hintTags.firstNotNullOfOrNull { normalize(it, supported) }?.let { return it }
        return defaultLang
    }

    /** Next supported language after [current] (cycles); [current] itself if there is no choice. */
    fun toggle(current: String, supported: List<String>): String {
        if (supported.size < 2) return current
        val i = supported.indexOf(current)
        return supported[(i + 1) % supported.size]
    }

    /** RecognizerIntent.EXTRA_LANGUAGE: any 2-3 letter primary tag is passed on, otherwise null. */
    fun fromExtra(extra: String?): String? = primary(extra)
}
