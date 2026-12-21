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
class ViskaPrefs(private val sp: SharedPreferences, private val secrets: SecretStore? = null) {
    constructor(context: Context) : this(context.applicationContext
        .getSharedPreferences("viska_voice", Context.MODE_PRIVATE),
        KeystoreSecretStore(context.applicationContext.getSharedPreferences("viska_voice", Context.MODE_PRIVATE)))

    init { migrateServers() }

    private fun migrateServers() {
        if (sp.getInt(K_SCHEMA, 0) >= 2) return
        val oldJson = sp.getString(K_SERVERS, null)
        val oldToken = sp.getString(K_TOKEN, "").orEmpty()
        val oldIndex = try {
            (Json.parseToJsonElement(oldJson ?: "[]") as JsonArray).indexOfFirst {
                ((it as? JsonObject)?.get("enabled") as? JsonPrimitive)?.booleanOrNull == true
            }
        } catch (_: Exception) { -1 }
        val migrated = decodeServers(oldJson).map { server ->
            server.copy(url = Protocol.displayUrl(server.url) ?: server.url,
                token = server.token.ifEmpty { oldToken })
        }
        sp.edit().putString(K_SERVERS, encodeServers(migrated))
            .putInt(K_ACTIVE, if (migrated.isEmpty()) -1 else oldIndex.coerceAtLeast(0))
            .remove(K_TOKEN).putInt(K_SCHEMA, 2).commit()
    }

    var servers: List<ServerConfig>
        get() = decodeServers(sp.getString(K_SERVERS, null))
        set(v) { saveServers(v) }

    var activeServerIndex: Int
        get() = clamp(sp.getInt(K_ACTIVE, 0), servers.size)
        set(value) { setActive(value) }

    val activeServer: ServerConfig? get() = servers.getOrNull(activeServerIndex)

    fun saveServers(list: List<ServerConfig>) {
        val index = clamp(sp.getInt(K_ACTIVE, 0), list.size)
        sp.edit().putString(K_SERVERS, encodeServers(list)).putInt(K_ACTIVE, index).apply()
    }

    fun setActive(index: Int) {
        sp.edit().putInt(K_ACTIVE, clamp(index, servers.size)).apply()
    }

    fun updateServer(index: Int, server: ServerConfig) {
        val list = servers.toMutableList()
        if (index !in list.indices) return
        list[index] = server
        saveServers(list)
    }

    fun addServer(server: ServerConfig): Int {
        val list = servers + server
        saveServers(list)
        return list.lastIndex
    }

    fun removeServer(index: Int) {
        val list = servers.toMutableList()
        if (index !in list.indices) return
        val active = activeServerIndex
        list.removeAt(index)
        val newActive = when {
            list.isEmpty() -> -1
            index == active -> 0
            index < active -> active - 1
            else -> active
        }
        sp.edit().putString(K_SERVERS, encodeServers(list)).putInt(K_ACTIVE, newActive).apply()
    }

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

    /** Comma separated languages the keyboard may select ("Languages that follow the keyboard"). */
    var followLanguages: String
        get() = sp.getString(K_FOLLOW_LANGS, "sv,en") ?: "sv,en"
        set(v) = sp.edit().putString(K_FOLLOW_LANGS, v).apply()

    var proofread: ProofreadMode
        get() = ProofreadMode.fromWire(sp.getString(K_PROOF, ProofreadMode.INTUITIVE.wire))
        set(v) = sp.edit().putString(K_PROOF, v.wire).apply()

    /**
     * Custom proofreading prompt sent to the host; empty = the host's default prompt. A saved copy of a
     * standard prompt (see [BuiltInPrompts]) is removed when read.
     */
    var proofreadPrompt: String
        get() {
            val saved = sp.getString(K_PROMPT, "") ?: ""
            if (saved.isEmpty() || !BuiltInPrompts.isBuiltIn(saved)) return saved
            sp.edit().remove(K_PROMPT).apply()
            return ""
        }
        set(v) = sp.edit().putString(K_PROMPT, v.take(Protocol.MAX_PROMPT_CHARS)).apply()

    var progressive: Boolean
        get() = sp.getBoolean(K_PROGRESSIVE, true)
        set(v) = sp.edit().putBoolean(K_PROGRESSIVE, v).apply()

    /** The start guide has been completed or skipped on this phone. */
    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(value) { sp.edit().putBoolean("onboarding_done", value).apply() }

    var engineMode: String
        get() = sp.getString("engine_mode", null)?.takeIf { it == "server" || it == "device" }
            ?: if (activeServer != null) "server" else "device"
        set(value) { require(value == "server" || value == "device"); sp.edit().putString("engine_mode", value).apply() }

    fun localModelFor(lang: String): String = sp.getString("local_model_${if (lang == "sv") "sv" else "other"}", null)
        ?: if (lang == "sv") "kb-whisper-small-ggml-q5" else "whisper-small-ggml-q5"
    fun setLocalModelFor(lang: String, id: String) {
        sp.edit().putString("local_model_${if (lang == "sv") "sv" else "other"}", id).apply()
    }
    var localProgressive: Boolean
        get() = sp.getBoolean("local_progressive", true)
        set(value) = sp.edit().putBoolean("local_progressive", value).apply()
    var deviceFallbackAuto: Boolean
        get() = sp.getBoolean("device_fallback_auto", false)
        set(value) = sp.edit().putBoolean("device_fallback_auto", value).apply()
    var cloudProofread: Boolean
        get() = sp.getBoolean("cloud_proofread", true)
        set(value) = sp.edit().putBoolean("cloud_proofread", value).apply()
    var cloudProofreadModel: String
        get() = migrateCloudProofreadModel(sp.getString("cloud_proofread_model", null)).also { migrated ->
            // Persist the migration once, so the old default is gone from storage.
            if (sp.getString("cloud_proofread_model", null) in LEGACY_CLOUD_PROOFREAD_MODELS) {
                sp.edit().putString("cloud_proofread_model", migrated).apply()
            }
        }
        set(value) = sp.edit().putString("cloud_proofread_model", value).apply()
    val hasOllamaKey: Boolean get() = !secrets?.get().isNullOrBlank()
    fun setOllamaKey(value: String) { requireNotNull(secrets).set(value) }
    fun clearOllamaKey() { secrets?.clear() }

    var showPartials: Boolean
        get() = sp.getBoolean(K_PARTIALS, false)
        set(v) = sp.edit().putBoolean(K_PARTIALS, v).apply()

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

    /**
     * Try the next server when the selected one fails (default on). The selected server is always first,
     * the others follow in the order of the list.
     */
    var serverFallback: Boolean
        get() = sp.getBoolean(K_FALLBACK, true)
        set(v) = sp.edit().putBoolean(K_FALLBACK, v).apply()

    /** List the latest dictations (default on, in memory only). Turning it off clears them. */
    var recentSegmentsEnabled: Boolean
        get() = sp.getBoolean(K_RECENT_ON, true)
        set(v) = sp.edit().putBoolean(K_RECENT_ON, v).apply()

    /** Also keep the list, encrypted, on this phone so it survives a restart (default off, opt-in). */
    var recentSegmentsPersist: Boolean
        get() = sp.getBoolean(K_RECENT_PERSIST, false)
        set(v) = sp.edit().putBoolean(K_RECENT_PERSIST, v).apply()

    /** How many recent segments to keep, 1..50 (default 5). */
    var recentSegmentsLimit: Int
        get() = sp.getInt(K_RECENT_LIMIT, DEFAULT_RECENT_LIMIT).coerceIn(MIN_RECENT_LIMIT, MAX_RECENT_LIMIT)
        set(v) = sp.edit().putInt(K_RECENT_LIMIT, v.coerceIn(MIN_RECENT_LIMIT, MAX_RECENT_LIMIT)).apply()

    /**
     * Calls [onChange] when the recent-segments settings change. The returned handle must be kept
     * referenced by the caller (SharedPreferences holds its listeners weakly).
     */
    fun observeRecentSegmentsSettings(onChange: () -> Unit): Any {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == K_RECENT_ON || key == K_RECENT_PERSIST || key == K_RECENT_LIMIT) onChange()
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    /** The servers to try after the selected one: the others, in list order, that have an address and a token. */
    private fun fallbackServerList(): List<ServerConfig> {
        if (!serverFallback) return emptyList()
        val active = activeServerIndex
        return servers.filterIndexed { i, s -> i != active && s.url.isNotBlank() && s.token.isNotBlank() }
    }

    fun sessionConfig() = SessionConfig(
        server = activeServer, fallbackServers = fallbackServerList(), lang = defaultLanguage(),
        engineMode = engineMode, localModelId = localModelFor(defaultLanguage()),
        localProgressive = localProgressive, deviceFallbackAuto = deviceFallbackAuto,
        cloudProofread = cloudProofread, cloudProofreadModel = cloudProofreadModel,
        ollamaKey = if (cloudProofread) secrets?.get() else null,
        proofread = proofread, proofreadPrompt = proofreadPrompt.trim().ifEmpty { null },
        progressive = progressive, showPartials = showPartials,
        silenceSeconds = silenceSeconds.toDouble(),
        maxAudioSeconds = maxMinutes * 60.0,
    )

    companion object {
        /** Default Ollama Cloud model for proofreading on the phone (the one place it is defined). */
        const val DEFAULT_CLOUD_PROOFREAD_MODEL = "deepseek-v4.1-flash:1214"

        /** Earlier defaults; a saved value that is exactly one of these is moved to the new default. */
        val LEGACY_CLOUD_PROOFREAD_MODELS = setOf("deepseek-v4.1-flash:1017", "deepseek-v4.1-flash", "kimi-k3")

        /** Null or an earlier default becomes [DEFAULT_CLOUD_PROOFREAD_MODEL]; the user's own choice is kept. */
        fun migrateCloudProofreadModel(saved: String?): String =
            if (saved == null || saved in LEGACY_CLOUD_PROOFREAD_MODELS) DEFAULT_CLOUD_PROOFREAD_MODEL else saved

        private const val K_SERVERS = "servers"
        private const val K_TOKEN = "token"
        private const val K_ACTIVE = "active_server"
        private const val K_SCHEMA = "servers_schema"

        private fun clamp(index: Int, size: Int) = if (size == 0) -1 else index.coerceIn(0, size - 1)
        private const val K_FOLLOW = "follow_keyboard"
        private const val K_FOLLOW_LANGS = "follow_languages"
        private const val K_PROOF = "proofread"
        private const val K_PROMPT = "proofread_prompt"
        private const val K_PROGRESSIVE = "progressive"
        private const val K_PARTIALS = "show_partials"
        private const val K_TIMINGS = "show_timings"
        private const val K_SILENCE = "silence_seconds"
        private const val K_MAX_MIN = "max_minutes"
        private const val K_DIAG = "diagnostics"
        private const val K_FALLBACK = "server_fallback"
        private const val K_RECENT_ON = "recent_segments_enabled"
        private const val K_RECENT_PERSIST = "recent_segments_persist"
        private const val K_RECENT_LIMIT = "recent_segments_limit"
        const val DEFAULT_RECENT_LIMIT = 5
        const val MIN_RECENT_LIMIT = 1
        const val MAX_RECENT_LIMIT = 50

        /** Public builds ship with no servers; the user pairs with their own Viska host. */
        val DEFAULT_SERVERS: List<ServerConfig> = emptyList()

        fun encodeServers(list: List<ServerConfig>): String = buildJsonArray {
            list.forEach {
                add(buildJsonObject { put("label", it.label); put("url", it.url); put("token", it.token); put("pin", it.pin) })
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
                        (o["token"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        (o["pin"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    )
                }
            } catch (e: Exception) {
                DEFAULT_SERVERS
            }
        }
    }
}
