package se.idealvision.viska.voice.proofread

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

fun interface CloudProofreader { suspend fun proofread(text: String, lang: String, prompt: String?, model: String, key: String): String }

class CloudKeyRejected : IOException("Ollama Cloud rejected the API key")

/** Mirrors desktop OllamaCloudProofreader: streamed /api/chat, temperature zero, no reasoning. */
class OllamaCloud(
    private val promptJson: (String) -> String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build(),
    private val baseUrl: String = "https://ollama.com",
) : CloudProofreader {
    constructor(context: Context) : this({ lang -> context.assets.open("prompts/${if (lang == "sv") "sv" else "en"}.json")
        .bufferedReader().use { it.readText() } })

    fun requestBody(text: String, lang: String, prompt: String?, model: String): JSONObject {
        val data = JSONObject(promptJson(lang))
        val system = (prompt?.trim()?.takeIf { it.isNotEmpty() } ?: data.getString("intuitive")) +
            "\n\n" + data.optString("frame")
        return JSONObject().put("model", model)
            .put("messages", org.json.JSONArray().put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", "<dictation>\n$text\n</dictation>")))
            .put("stream", true).put("options", JSONObject().put("temperature", 0)).put("think", false)
    }

    override suspend fun proofread(text: String, lang: String, prompt: String?, model: String, key: String): String =
        withContext(Dispatchers.IO) {
            if (text.isBlank()) return@withContext text
            val request = Request.Builder().url("$baseUrl/api/chat")
                .header("Authorization", "Bearer $key")
                .post(requestBody(text, lang, prompt, model).toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (response.code == 401) throw CloudKeyRejected()
                if (!response.isSuccessful) throw IOException("Ollama Cloud HTTP ${response.code}")
                val result = StringBuilder()
                val reader = response.body?.charStream()?.buffered() ?: throw IOException("Empty response")
                reader.forEachLine { line ->
                    if (line.isNotBlank()) {
                        val obj = JSONObject(line)
                        if (obj.has("error")) throw IOException("Ollama Cloud error")
                        result.append(obj.optJSONObject("message")?.optString("content").orEmpty())
                    }
                }
                val cleaned = result.toString().replace(Regex("</?dictation>", RegexOption.IGNORE_CASE), "").trim()
                if (cleaned.isEmpty()) throw IOException("Empty response")
                cleaned
            }
        }
}
