package se.idealvision.viska.voice.net

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val version: String, val url: String = UpdateChecker.DOWNLOAD_URL) : UpdateResult
    data class Failed(val message: UiText) : UpdateResult
}

class UpdateChecker(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build(),
) {
    suspend fun check(currentVersion: String): UpdateResult = withContext(Dispatchers.IO) {
        try {
            client.newCall(Request.Builder().url(MANIFEST_URL).build()).execute().use { response ->
                if (!response.isSuccessful) UpdateResult.Failed(UiText.Res(R.string.http_error, listOf(response.code)))
                else parse(response.body?.string().orEmpty(), currentVersion)
            }
        } catch (_: Exception) {
            UpdateResult.Failed(UiText.Res(R.string.update_network_error))
        }
    }

    companion object {
        const val MANIFEST_URL = "https://getviska.app/data/versions.json"
        const val DOWNLOAD_URL = "https://getviska.app/voice/"

        /** Returns null for malformed version numbers. */
        fun compareVersions(a: String, b: String): Int? {
            fun parts(version: String): List<Long>? {
                val segments = version.split('.')
                if (segments.isEmpty()) return null
                return segments.map { segment ->
                    if (segment.isEmpty() || !segment.all(Char::isDigit)) return null
                    segment.toLongOrNull() ?: return null
                }
            }
            val left = parts(a) ?: return null
            val right = parts(b) ?: return null
            for (i in 0 until maxOf(left.size, right.size)) {
                val diff = left.getOrElse(i) { 0L }.compareTo(right.getOrElse(i) { 0L })
                if (diff != 0) return diff
            }
            return 0
        }

        fun parse(body: String, currentVersion: String): UpdateResult = try {
            val root = Json.parseToJsonElement(body) as? JsonObject
            val voice = root?.get("voice") as? JsonObject
            val version = (voice?.get("version") as? JsonPrimitive)?.contentOrNull
            val apk = voice?.get("apk") as? JsonObject
            val file = (apk?.get("file") as? JsonPrimitive)?.contentOrNull
            if (version.isNullOrBlank() || file.isNullOrBlank()) UpdateResult.Failed(UiText.Res(R.string.invalid_version_response))
            else when (compareVersions(version, currentVersion)) {
                null -> UpdateResult.Failed(UiText.Res(R.string.invalid_version_number))
                1 -> UpdateResult.Available(version)
                else -> UpdateResult.UpToDate
            }
        } catch (_: Exception) {
            UpdateResult.Failed(UiText.Res(R.string.invalid_version_response))
        }
    }
}
