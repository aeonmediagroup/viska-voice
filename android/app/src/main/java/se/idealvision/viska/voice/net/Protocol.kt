package se.idealvision.viska.voice.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Proofreading mode sent in the start message. */
enum class ProofreadMode(val wire: String) {
    OFF("off"),
    INTUITIVE("intuitive");

    companion object {
        fun fromWire(s: String?): ProofreadMode = entries.firstOrNull { it.wire == s } ?: INTUITIVE
    }
}

data class Timings(val asrMs: Long?, val proofMs: Long?, val totalMs: Long?)

data class DictationResult(
    val raw: String,
    val text: String,
    val proofreadApplied: Boolean,
    val warning: String?,
    val audioMs: Long?,
    val timings: Timings?,
    val notice: se.idealvision.viska.voice.ui.UiText? = null,
)

/** Messages the server may send on /v1/dictate. */
sealed interface ServerMessage {
    data class Ready(val maxAudioSeconds: Double? = null, val progressive: Boolean = false) : ServerMessage
    data class Partial(val seq: Long, val text: String) : ServerMessage
    data class Result(val result: DictationResult) : ServerMessage
    data class Error(val code: String, val message: String, val maxAudioSeconds: Double? = null) : ServerMessage
    /** Anything we could not understand (malformed JSON, unknown type). */
    data class Unknown(val text: String) : ServerMessage
}

/** Pure encode/decode of PROTOCOL.md v1 (no I/O). */
object Protocol {
    const val SAMPLE_RATE = 16000
    const val PATH = "/v1/dictate"

    private val json = Json { ignoreUnknownKeys = true }

    /** Longest custom proofreading prompt the app stores and sends (HOST_PROTOCOL "prompt"). */
    const val MAX_PROMPT_CHARS = 16_000

    /**
     * Limit of a host that does not advertise `max_prompt_chars` in /health. Such a host answers
     * bad_request to anything longer.
     */
    const val LEGACY_MAX_PROMPT_CHARS = 4_000

    /** A host refuses a longer text message (UTF-8 bytes). */
    const val MAX_TEXT_MESSAGE_BYTES = 32_768

    /** Length of a prompt as the host counts it: code points. */
    fun promptLength(prompt: String): Int = prompt.codePointCount(0, prompt.length)

    /**
     * [prompt] replaces the host's proofreading instructions for this dictation. Hosts
     * that do not know the field ignore it; blank prompts are not sent. A prompt longer than
     * [maxPromptChars] (the host's limit), or one that would make the message too big, is left
     * out so that the host uses its own instead of refusing the dictation.
     */
    fun encodeStart(
        lang: String, proofread: ProofreadMode, sampleRate: Int = SAMPLE_RATE,
        model: String? = null, prompt: String? = null, progressive: Boolean = false, codec: String? = null,
        maxPromptChars: Int = LEGACY_MAX_PROMPT_CHARS,
    ): String {
        fun message(own: String?) = buildJsonObject {
            put("type", "start")
            put("lang", lang)
            put("proofread", proofread.wire)
            put("sample_rate", sampleRate)
            if (model != null) put("model", model)
            if (own != null) put("prompt", own)
            if (progressive) put("progressive", true)
            if (codec == "opus") put("codec", codec)
        }.toString()
        val limit = minOf(maxPromptChars, MAX_PROMPT_CHARS)
        val own = prompt?.trim()?.takeIf { it.isNotEmpty() && promptLength(it) <= limit }
        val full = message(own)
        return if (own != null && full.toByteArray(Charsets.UTF_8).size > MAX_TEXT_MESSAGE_BYTES) message(null) else full
    }

    /** [proofread] and [lang], when given, override the values from the start message. */
    fun encodeEnd(proofread: ProofreadMode? = null, lang: String? = null): String =
        if (proofread == null && lang == null) """{"type":"end"}"""
        else buildJsonObject {
            put("type", "end")
            if (proofread != null) put("proofread", proofread.wire)
            if (lang != null) put("lang", lang)
        }.toString()
    fun encodeCancel(): String = """{"type":"cancel"}"""

    fun decode(text: String): ServerMessage {
        val obj: JsonObject = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return ServerMessage.Unknown(text)

        return when (obj.str("type")) {
            "ready" -> ServerMessage.Ready(obj.double("max_audio_seconds"), (obj["progressive"] as? JsonPrimitive)?.booleanOrNull ?: false)
            "partial" -> {
                val seq = (obj["seq"] as? JsonPrimitive)?.longOrNull
                val partialText = obj.str("text")
                if (seq == null || partialText == null) ServerMessage.Unknown(text)
                else ServerMessage.Partial(seq, partialText)
            }
            "result" -> {
                val raw = obj.str("raw") ?: obj.str("text") ?: ""
                val txt = obj.str("text") ?: raw
                val timings = (obj["timings"] as? JsonObject)?.let {
                    Timings(it.long("asr_ms"), it.long("proof_ms"), it.long("total_ms"))
                }
                ServerMessage.Result(
                    DictationResult(
                        raw = raw,
                        text = txt,
                        proofreadApplied = (obj["proofread_applied"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        warning = obj.str("warning"),
                        audioMs = obj.long("audio_ms"),
                        timings = timings,
                    )
                )
            }
            "error" -> ServerMessage.Error(obj.str("code") ?: "internal", obj.str("message") ?: "", obj.double("max_audio_seconds"))
            else -> ServerMessage.Unknown(text)
        }
    }

    /**
     * Turns a user supplied server URL (wss://host, https://host, host, optional path) into the
     * dictation WebSocket URL. Returns null when blank.
     */
    fun dictateUrl(base: String): String? {
        val b = normalizeBase(base) ?: return null
        val ws = when {
            b.startsWith("https://") -> "wss://" + b.removePrefix("https://")
            b.startsWith("http://") -> "ws://" + b.removePrefix("http://")
            else -> b
        }
        return if (ws.endsWith(PATH)) ws else ws + PATH
    }

    /** HTTP(S) URL for /health derived from the same base. */
    fun healthUrl(base: String): String? {
        val b = normalizeBase(base) ?: return null
        val http = when {
            b.startsWith("wss://") -> "https://" + b.removePrefix("wss://")
            b.startsWith("ws://") -> "http://" + b.removePrefix("ws://")
            else -> b
        }
        return http.removeSuffix(PATH) + "/health"
    }

    /** HTTP(S) URL for GET /v1/models (host mode) derived from the same base. */
    fun modelsUrl(base: String): String? = healthUrl(base)?.removeSuffix("/health")?.plus("/v1/models")

    /** Canonical https:// address for display and storage; rejects absent hosts, cleartext and unknown schemes. */
    fun displayUrl(raw: String): String? = canonical(raw, allowCleartext = false)

    private fun canonical(raw: String, allowCleartext: Boolean): String? {
        val trimmed = raw.trim()
        if (trimmed.contains("://") && trimmed.substringAfter("://").substringBefore('/').isEmpty()) return null
        val input = trimmed.trimEnd('/')
        if (input.isEmpty()) return null
        val scheme = input.substringBefore("://", "").lowercase()
        val body = if (scheme.isEmpty()) input else input.substringAfter("://")
        // Android blocks cleartext traffic for this app, so only TLS addresses are offered.
        val prefix = when (scheme) {
            "", "https", "wss" -> "https://"
            "http", "ws" -> if (allowCleartext) "http://" else return null
            else -> return null
        }
        val authority = body.substringBefore('/')
        if (authority.isBlank() || authority.any { it.isWhitespace() || it == '?' || it == '#' }) return null
        // "host:" or "ftp:" half-typed: a port must be digits.
        if (':' in authority && !authority.startsWith("[")) {
            val port = authority.substringAfterLast(':')
            if (port.isEmpty() || port.length > 5 || !port.all { it.isDigit() }) return null
        }
        val normalized = prefix + body
        return normalized.removeSuffix(PATH).removeSuffix("/health")
    }

    private fun normalizeBase(base: String): String? = canonical(base, allowCleartext = true)

    private fun JsonObject.str(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.double(k: String): Double? =
        (this[k] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it > 0.0 }

    private fun JsonObject.long(k: String): Long? {
        val p = (this[k] as? JsonPrimitive) ?: return null
        return p.longOrNull ?: p.contentOrNull?.toDoubleOrNull()?.toLong()
    }

    @Suppress("unused")
    private fun JsonElement.asInt(): Int? = (this as? JsonPrimitive)?.intOrNull
}
