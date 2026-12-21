package se.idealvision.viska.voice.net

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class HealthResult(
    val ok: Boolean,
    val rttMs: Long?,
    val ready: Boolean = false,
    val model: String? = null,
    val device: String? = null,
    val proofread: Boolean? = null,
    val proofreadReason: String? = null,
    val error: UiText? = null,
    val features: Set<String> = emptySet(),
    /** Longest client proofreading prompt the host accepts. */
    val maxPromptChars: Int = Protocol.LEGACY_MAX_PROMPT_CHARS,
)

/** What a host reports on GET /v1/models: model per language and the models currently loaded. */
data class ModelsInfo(val effective: Map<String, String>, val loaded: List<String>)

sealed interface ModelsResult {
    data class Ok(val info: ModelsInfo) : ModelsResult
    /** 404: the old standalone server has no /v1/models. */
    data object NotAvailable : ModelsResult
    data class Failed(val error: UiText) : ModelsResult
}

class HealthChecker(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(4, TimeUnit.SECONDS)
        .connectTimeout(3, TimeUnit.SECONDS)
        .build(),
) {
    /** Without a pin the plain client is used unchanged. */
    private fun clientFor(pin: String): OkHttpClient = if (pin.isEmpty()) client else PinnedTls.client(client, pin)

    /** GET {base}/health (no token needed). Never throws. */
    suspend fun check(serverBase: String, pin: String = ""): HealthResult = withContext(Dispatchers.IO) {
        val url = Protocol.healthUrl(serverBase) ?: return@withContext HealthResult(false, null, error = UiText.Res(R.string.invalid_address))
        val t0 = System.nanoTime()
        try {
            clientFor(pin).newCall(Request.Builder().url(url).build()).execute().use { r ->
                val rtt = (System.nanoTime() - t0) / 1_000_000
                if (!r.isSuccessful) return@use HealthResult(false, rtt, error = UiText.Res(R.string.http_error, listOf(r.code)))
                parse(r.body?.string().orEmpty(), rtt)
            }
        } catch (e: Exception) {
            HealthResult(false, null, error = ConnectionErrors.describe(e, serverBase, pin))
        }
    }

    /** GET {base}/v1/models with the bearer token. Never throws; 404 is [ModelsResult.NotAvailable]. */
    suspend fun models(serverBase: String, token: String, pin: String = ""): ModelsResult = withContext(Dispatchers.IO) {
        val url = Protocol.modelsUrl(serverBase) ?: return@withContext ModelsResult.Failed(UiText.Res(R.string.invalid_address))
        try {
            val req = Request.Builder().url(url).apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }.build()
            clientFor(pin).newCall(req).execute().use { r ->
                when {
                    r.code == 404 -> ModelsResult.NotAvailable
                    r.code == 401 -> ModelsResult.Failed(UiText.Res(R.string.invalid_token_401))
                    !r.isSuccessful -> ModelsResult.Failed(UiText.Res(R.string.http_error, listOf(r.code)))
                    else -> parseModels(r.body?.string().orEmpty())
                }
            }
        } catch (e: Exception) {
            ModelsResult.Failed(ConnectionErrors.describe(e, serverBase, pin))
        }
    }

    companion object {
        fun parseModels(body: String): ModelsResult = try {
            val o = Json.parseToJsonElement(body) as JsonObject
            val eff = (o["effective"] as? JsonObject).orEmpty()
                .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
            val loaded = (o["loaded"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ModelsResult.Ok(ModelsInfo(eff, loaded))
        } catch (e: Exception) {
            ModelsResult.Failed(UiText.Res(R.string.invalid_response))
        }

        fun parse(body: String, rtt: Long): HealthResult = try {
            val o = Json.parseToJsonElement(body) as JsonObject
            HealthResult(
                ok = o["status"]?.jsonPrimitive?.contentOrNull == "ok",
                rttMs = rtt,
                ready = o["ready"]?.jsonPrimitive?.booleanOrNull ?: false,
                features = (o["features"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }.toSet(),
                model = o["model"]?.jsonPrimitive?.contentOrNull,
                device = o["device"]?.jsonPrimitive?.contentOrNull,
                proofread = o["proofread"]?.jsonPrimitive?.booleanOrNull,
                proofreadReason = (o["proofread_reason"] as? JsonPrimitive)?.contentOrNull,
                maxPromptChars = (o["max_prompt_chars"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                    ?.takeIf { it > 0 } ?: Protocol.LEGACY_MAX_PROMPT_CHARS,
            )
        } catch (e: Exception) {
            HealthResult(false, rtt, error = UiText.Res(R.string.invalid_response))
        }
    }
}
