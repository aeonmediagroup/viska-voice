package se.idealvision.viska.voice.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import se.idealvision.viska.voice.net.ProofreadMode
import se.idealvision.viska.voice.net.Protocol
import se.idealvision.viska.voice.net.ServerConfig
import se.idealvision.viska.voice.lang.LanguageMemory
import se.idealvision.viska.voice.lang.LanguageResolver
import se.idealvision.viska.voice.lang.StringStore
import se.idealvision.viska.voice.session.DictationLimits
import se.idealvision.viska.voice.session.SessionConfig

/**
 * Private SharedPreferences. NOTE: the bearer token is stored in plain text in the app's private
 * storage (personal-use app; other apps cannot read it without root).
 */
class ViskaPrefs(context: Context) {
    private val sp: SharedPreferences = context.applicationContext
        .getSharedPreferences("viska_voice", Context.MODE_PRIVATE)

    var servers: List<ServerConfig>
        get() = decodeServers(sp.getString(K_SERVERS, null))
        set(v) = sp.edit().putString(K_SERVERS, encodeServers(v)).apply()

    var token: String
        get() = sp.getString(K_TOKEN, "") ?: ""
        set(v) = sp.edit().putString(K_TOKEN, v.trim()).apply()

    private val languageMemory = LanguageMemory(object : StringStore {
        override fun get(key: String) = sp.getString(key, null)
        override fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
        override fun remove(key: String) { sp.edit().remove(key).apply() }
    })

    /** "last" (default), "sv", "en" or "auto". */
    var language: String
        get() = languageMemory.setting
        set(v) { languageMemory.setting = v }

    /** Language of the previous dictation ("sv"/"en") or null. */
    val lastLanguage: String? get() = languageMemory.lastUsed

    /** Persists the language of this dictation (also when toggled with the chip). */
    fun rememberLanguage(lang: String) = languageMemory.remember(lang)

    /** Language for a dictation when no keyboard signal applies (last used, or the fixed setting). */
    fun defaultLanguage(): String = languageMemory.default(LanguageResolver.parseSupported(followLanguages))

    /** Follow the language of the keyboard that launched us (default on). */
    var followKeyboard: Boolean
        get() = sp.getBoolean(K_FOLLOW, true)
        set(v) = sp.edit().putBoolean(K_FOLLOW, v).apply()

    /** Comma separated languages the keyboard may select ("Språk som följer tangentbordet"). */
    var followLanguages: String
        get() = sp.getString(K_FOLLOW_LANGS, "sv,en") ?: "sv,en"
        set(v) = sp.edit().putString(K_FOLLOW_LANGS, v).apply()

    var proofread: ProofreadMode
        get() = ProofreadMode.fromWire(sp.getString(K_PROOF, ProofreadMode.INTUITIVE.wire))
        set(v) = sp.edit().putString(K_PROOF, v.wire).apply()

    /** Custom proofreading prompt sent to the host; empty = the host's default prompt. */
    var proofreadPrompt: String
        get() = sp.getString(K_PROMPT, "") ?: ""
        set(v) = sp.edit().putString(K_PROMPT, v.take(Protocol.MAX_PROMPT_CHARS)).apply()

    /** Silence auto-stop in seconds, one of [DictationLimits.SILENCE_OPTIONS]; 0 = off. */
    var silenceSeconds: Int
        get() = DictationLimits.snapSilence(
            try { sp.getFloat(K_SILENCE, DictationLimits.DEFAULT_SILENCE_SECONDS.toFloat()) } catch (e: ClassCastException) { DictationLimits.DEFAULT_SILENCE_SECONDS.toFloat() }
        )
        set(v) = sp.edit().putFloat(K_SILENCE, v.toFloat()).apply()

    /** Maximum length of one dictation in minutes, one of [DictationLimits.MAX_MINUTES_OPTIONS]. */
    var maxMinutes: Int
        get() = DictationLimits.snapMaxMinutes(sp.getInt(K_MAX_MIN, DictationLimits.DEFAULT_MAX_MINUTES))
        set(v) = sp.edit().putInt(K_MAX_MIN, v).apply()

    /** Show timings toast after dictation ("Visa tider efter diktering"). */
    var showTimings: Boolean
        get() = sp.getBoolean(K_TIMINGS, false)
        set(v) = sp.edit().putBoolean(K_TIMINGS, v).apply()

    /** Last 3 host-start diagnostics as JSON (see DiagnosticsFormatter). Never holds the token or transcripts. */
    var diagnosticsJson: String?
        get() = sp.getString(K_DIAG, null)
        set(v) = sp.edit().putString(K_DIAG, v).apply()

    fun sessionConfig() = SessionConfig(
        servers = servers, token = token, lang = defaultLanguage(),
        proofread = proofread, proofreadPrompt = proofreadPrompt.trim().ifEmpty { null },
        silenceSeconds = silenceSeconds.toDouble(),
        maxAudioSeconds = maxMinutes * 60.0,
    )

    companion object {
        private const val K_SERVERS = "servers"
        private const val K_TOKEN = "token"
        private const val K_FOLLOW = "follow_keyboard"
        private const val K_FOLLOW_LANGS = "follow_languages"
        private const val K_PROOF = "proofread"
        private const val K_PROMPT = "proofread_prompt"
        private const val K_TIMINGS = "show_timings"
        private const val K_SILENCE = "silence_seconds"
        private const val K_MAX_MIN = "max_minutes"
        private const val K_DIAG = "diagnostics"

        /** Public builds ship with no servers; the user pairs with their own Viska host. */
        val DEFAULT_SERVERS: List<ServerConfig> = emptyList()

        fun encodeServers(list: List<ServerConfig>): String = buildJsonArray {
            list.forEach {
                add(buildJsonObject { put("label", it.label); put("url", it.url); put("enabled", it.enabled) })
            }
        }.toString()

        fun decodeServers(s: String?): List<ServerConfig> {
            if (s == null) return DEFAULT_SERVERS
            return try {
                (Json.parseToJsonElement(s) as JsonArray).map {
                    val o = it as JsonObject
                    ServerConfig(
                        (o["label"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        (o["url"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        (o["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    )
                }
            } catch (e: Exception) {
                DEFAULT_SERVERS
            }
        }
    }
}
