package se.idealvision.viska.voice.local

import android.content.Context
import org.json.JSONObject
import java.io.InputStream

data class LocalModel(
    val id: String, val name: String, val languages: List<String>, val filename: String,
    val url: String, val sha256: String, val sizeBytes: Long, val license: String, val kind: String,
)

class ModelCatalog private constructor(val models: List<LocalModel>) {
    private val byId = models.associateBy { it.id }
    fun get(id: String): LocalModel = requireNotNull(byId[id]) { "Unknown model: $id" }
    companion object {
        fun fromAssets(context: Context): ModelCatalog = context.assets.open("local_models.json").use(::parse)
        fun parse(input: InputStream): ModelCatalog {
            val root = JSONObject(input.bufferedReader().use { it.readText() })
            require(root.getInt("version") == 1)
            val entries = root.getJSONArray("models")
            val models = (0 until entries.length()).map { i ->
                val obj = entries.getJSONObject(i)
                val langs = obj.getJSONArray("languages")
                LocalModel(obj.getString("id"), obj.getString("name"),
                    (0 until langs.length()).map(langs::getString), obj.getString("filename"),
                    obj.getString("url"), obj.getString("sha256"), obj.getLong("size_bytes"),
                    obj.getString("license"), obj.getString("kind"))
            }
            require(models.map { it.id }.distinct().size == models.size)
            require(models.all { it.sha256.matches(Regex("[a-f0-9]{64}")) && it.sizeBytes > 0 &&
                it.languages.isNotEmpty() && it.filename.matches(Regex("[a-zA-Z0-9._-]+")) &&
                it.url.startsWith("https://huggingface.co/") && "/resolve/[a-f0-9]{40}/".toRegex().containsMatchIn(it.url) })
            require(models.map { it.filename }.distinct().size == models.size)
            return ModelCatalog(models)
        }
    }
}
