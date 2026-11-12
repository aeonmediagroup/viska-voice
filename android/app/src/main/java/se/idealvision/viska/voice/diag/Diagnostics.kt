package se.idealvision.viska.voice.diag

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Device and app facts that go into a diagnostics report. Deliberately contains nothing that identifies the
 * user, and never the token, server addresses or transcripts.
 */
data class DeviceInfo(val sdkInt: Int, val fingerprint: String, val targetSdk: Int, val appVersion: String)

/** Result of one attempt to get a recording host ("a", "b" or "c"), with the full exception when it failed. */
data class AttemptRecord(
    val path: String,
    val ok: Boolean,
    val exceptionClass: String? = null,
    val message: String? = null,
    val cause: String? = null,
    val stack: List<String> = emptyList(),
) {
    companion object {
        const val MAX_STACK_LINES = 15

        fun success(path: String) = AttemptRecord(path, true)

        fun failure(path: String, t: Throwable) = AttemptRecord(
            path = path, ok = false,
            exceptionClass = t.javaClass.name,
            message = t.message,
            cause = generateSequence(t.cause) { it.cause }.take(3)
                .joinToString(" <- ") { "${it.javaClass.name}: ${it.message}" }.ifEmpty { null },
            stack = t.stackTrace.take(MAX_STACK_LINES).map { "at $it" },
        )
    }
}

/** One start sequence: every attempt that was made and which path ended up hosting the dictation. */
data class DiagnosticsEntry(
    val timeMillis: Long,
    val device: DeviceInfo,
    val attempts: List<AttemptRecord>,
    /** "a", "b", "c", or null when even the fallback failed. */
    val chosen: String?,
)

data class DiagnosticsLabels(
    val title: String,
    val error: String,
    val empty: String,
    val selected: String,
    val none: String,
    val attempt: String,
    val failed: String,
    val cause: String,
)

object DiagnosticsFormatter {
    fun format(entries: List<DiagnosticsEntry>, device: DeviceInfo, labels: DiagnosticsLabels, currentError: String? = null): String = buildString {
        appendLine(labels.title)
        appendLine("Version: ${device.appVersion}")
        appendLine("SDK_INT: ${device.sdkInt}, targetSdk: ${device.targetSdk}")
        appendLine("Build: ${device.fingerprint}")
        if (currentError != null) appendLine("${labels.error}: $currentError")
        if (entries.isEmpty()) {
            appendLine()
            appendLine(labels.empty)
        }
        entries.asReversed().forEachIndexed { i, e ->
            appendLine()
            appendLine("--- Start ${i + 1} (${Instant.ofEpochMilli(e.timeMillis)}) ---")
            appendLine("SDK_INT: ${e.device.sdkInt}, targetSdk: ${e.device.targetSdk}, version: ${e.device.appVersion}")
            appendLine("Build: ${e.device.fingerprint}")
            appendLine("${labels.selected}: ${e.chosen ?: labels.none}")
            e.attempts.forEach { a ->
                appendLine("${labels.attempt} ${a.path}: ${if (a.ok) "OK" else labels.failed}")
                if (!a.ok) {
                    appendLine("  ${a.exceptionClass}: ${a.message}")
                    a.cause?.let { appendLine("  ${labels.cause}: $it") }
                    a.stack.forEach { appendLine("    $it") }
                }
            }
        }
    }.trimEnd()

    fun encode(entries: List<DiagnosticsEntry>): String = buildJsonArray {
        entries.forEach { e ->
            add(buildJsonObject {
                put("t", e.timeMillis)
                put("sdk", e.device.sdkInt.toLong()); put("fp", e.device.fingerprint)
                put("target", e.device.targetSdk.toLong()); put("app", e.device.appVersion)
                e.chosen?.let { put("chosen", it) }
                put("attempts", buildJsonArray {
                    e.attempts.forEach { a ->
                        add(buildJsonObject {
                            put("path", a.path); put("ok", a.ok)
                            a.exceptionClass?.let { put("class", it) }
                            a.message?.let { put("msg", it) }
                            a.cause?.let { put("cause", it) }
                            put("stack", buildJsonArray { a.stack.forEach { add(JsonPrimitive(it)) } })
                        })
                    }
                })
            })
        }
    }.toString()

    fun decode(s: String?): List<DiagnosticsEntry> {
        if (s.isNullOrBlank()) return emptyList()
        return try {
            (Json.parseToJsonElement(s) as JsonArray).map { el ->
                val o = el as JsonObject
                fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                fun num(k: String) = (o[k] as? JsonPrimitive)?.longOrNull ?: 0L
                DiagnosticsEntry(
                    timeMillis = num("t"),
                    device = DeviceInfo(num("sdk").toInt(), str("fp").orEmpty(), num("target").toInt(), str("app").orEmpty()),
                    attempts = (o["attempts"] as JsonArray).map { ae ->
                        val a = ae as JsonObject
                        fun astr(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull
                        AttemptRecord(
                            path = astr("path").orEmpty(),
                            ok = (a["ok"] as? JsonPrimitive)?.booleanOrNull ?: false,
                            exceptionClass = astr("class"), message = astr("msg"), cause = astr("cause"),
                            stack = (a["stack"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                        )
                    },
                    chosen = str("chosen"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

/** Receives a finished start sequence. */
fun interface DiagnosticsSink { fun record(entry: DiagnosticsEntry) }

/** The last [max] entries, kept in memory and persisted through [save] (SharedPreferences in the app). */
class DiagnosticsLog(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    private val max: Int = 3,
) : DiagnosticsSink {
    private var mem: List<DiagnosticsEntry>? = null

    @Synchronized fun entries(): List<DiagnosticsEntry> =
        mem ?: DiagnosticsFormatter.decode(load()).takeLast(max).also { mem = it }

    @Synchronized override fun record(entry: DiagnosticsEntry) {
        val next = (entries() + entry).takeLast(max)
        mem = next
        save(DiagnosticsFormatter.encode(next))
    }

    fun report(device: DeviceInfo, labels: DiagnosticsLabels, currentError: String? = null): String =
        DiagnosticsFormatter.format(entries(), device, labels, currentError)
}
