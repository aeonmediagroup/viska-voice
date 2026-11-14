package se.idealvision.viska.voice.local

import org.json.JSONObject
import java.io.InputStream

data class LocalSegment(val text: String, val t0Ms: Long, val t1Ms: Long)
data class LocalResult(val text: String, val segments: List<LocalSegment>)

/** Port of desktop/src/viska/core/engines/base.py; patterns from desktop/src/viska/data/hallucinations.json. */
class TextCleanup private constructor(private val patterns: List<Regex>) {
    companion object {
        fun parse(stream: InputStream): TextCleanup {
            val array = JSONObject(stream.bufferedReader().use { it.readText() }).getJSONArray("patterns")
            return TextCleanup((0 until array.length()).map { Regex(array.getString(it), RegexOption.IGNORE_CASE) })
        }
    }
    private val nonSpeech = Regex("\\[[^]]*]|\\([^)]*\\)|<\\|[^|>]*\\|>|[♪♫]+")
    private val edgePunctuation = " \t\n.,!?…:;\"'«»”“-–—"
    private val sentenceBreak = Regex("(?<=[.!?…])\\s+")
    fun stripNonSpeech(text: String): String = text.replace(nonSpeech, " ").trim().replace(Regex("\\s+"), " ")
    fun isEdgeHallucination(text: String): Boolean {
        val stripped = stripNonSpeech(text).trim(*edgePunctuation.toCharArray())
        return stripped.isNotEmpty() && patterns.any { it.matches(stripped) }
    }
    private fun blank(text: String): Boolean = stripNonSpeech(text).trim(*edgePunctuation.toCharArray()).isEmpty()
    fun stripEdgeSentences(text: String, leading: Boolean): String {
        val parts = text.trim().split(sentenceBreak).toMutableList()
        if (parts.size < 2) return text
        var changed = false
        while (parts.size > 1 && isEdgeHallucination(if (leading) parts.first() else parts.last())) {
            if (leading) parts.removeAt(0) else parts.removeAt(parts.lastIndex)
            changed = true
        }
        return if (changed) parts.joinToString(" ") else text
    }
    fun dropEdgeHallucinations(segments: List<LocalSegment>): List<LocalSegment> {
        var start = 0; var end = segments.size
        while (start < end && (blank(segments[start].text) || isEdgeHallucination(segments[start].text))) start++
        while (end > start && (blank(segments[end - 1].text) || isEdgeHallucination(segments[end - 1].text))) end--
        if (start == end) return emptyList()
        val result = segments.subList(start, end).toMutableList()
        result[0] = result[0].copy(text = stripEdgeSentences(result[0].text, leading = true))
        result[result.lastIndex] = result.last().copy(text = stripEdgeSentences(result.last().text, leading = false))
        return result
    }
    fun clean(segments: List<LocalSegment>): LocalResult {
        val kept = dropEdgeHallucinations(segments)
        return LocalResult(stripNonSpeech(kept.joinToString(" ") { it.text }), kept)
    }
}
