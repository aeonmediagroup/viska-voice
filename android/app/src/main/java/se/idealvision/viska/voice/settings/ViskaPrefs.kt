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
import se.idealvision.viska.voice.net.ServerConfig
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

    /** "sv", "en" or "auto". */
    var language: String
        get() = sp.getString(K_LANG, "sv") ?: "sv"
        set(v) = sp.edit().putString(K_LANG, v).apply()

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

    var silenceSeconds: Float
        get() = sp.getFloat(K_SILENCE, 2.0f)
        set(v) = sp.edit().putFloat(K_SILENCE, v).apply()

    /** Show timings toast after dictation ("Visa tider efter diktering"). */
    var showTimings: Boolean
        get() = sp.getBoolean(K_TIMINGS, false)
        set(v) = sp.edit().putBoolean(K_TIMINGS, v).apply()

    fun sessionConfig() = SessionConfig(
        servers = servers, token = token, lang = language,
        proofread = proofread, silenceSeconds = silenceSeconds.toDouble(),
    )

    companion object {
        private const val K_SERVERS = "servers"
        private const val K_TOKEN = "token"
        private const val K_LANG = "lang"
        private const val K_FOLLOW = "follow_keyboard"
        private const val K_FOLLOW_LANGS = "follow_languages"
        private const val K_PROOF = "proofread"
        private const val K_TIMINGS = "show_timings"
        private const val K_SILENCE = "silence_seconds"

        val DEFAULT_SERVERS = listOf(
            ServerConfig("5090", "wss://my-pc.tail1234.ts.net", true),
            ServerConfig("Mac mini", "wss://my-mac.tail1234.ts.net", false),
        )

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
