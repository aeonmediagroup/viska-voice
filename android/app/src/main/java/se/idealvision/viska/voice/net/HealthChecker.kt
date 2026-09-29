package se.idealvision.viska.voice.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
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
    val error: String? = null,
)

class HealthChecker(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(4, TimeUnit.SECONDS)
        .connectTimeout(3, TimeUnit.SECONDS)
        .build(),
) {
    /** GET {base}/health (no token needed). Never throws. */
    suspend fun check(serverBase: String): HealthResult = withContext(Dispatchers.IO) {
        val url = Protocol.healthUrl(serverBase) ?: return@withContext HealthResult(false, null, error = "Ogiltig adress")
        val t0 = System.nanoTime()
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                val rtt = (System.nanoTime() - t0) / 1_000_000
                if (!r.isSuccessful) return@use HealthResult(false, rtt, error = "HTTP ${r.code}")
                parse(r.body?.string().orEmpty(), rtt)
            }
        } catch (e: Exception) {
            HealthResult(false, null, error = e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        fun parse(body: String, rtt: Long): HealthResult = try {
            val o = Json.parseToJsonElement(body) as JsonObject
            HealthResult(
                ok = o["status"]?.jsonPrimitive?.contentOrNull == "ok",
                rttMs = rtt,
                ready = o["ready"]?.jsonPrimitive?.booleanOrNull ?: false,
                model = o["model"]?.jsonPrimitive?.contentOrNull,
                device = o["device"]?.jsonPrimitive?.contentOrNull,
                proofread = o["proofread"]?.jsonPrimitive?.booleanOrNull,
            )
        } catch (e: Exception) {
            HealthResult(false, rtt, error = "Ogiltigt svar")
        }
    }
}
