package se.idealvision.viska.voice.text

/** Pure spacing/capitalisation heuristic for committing dictated text into a field. */
object TextInsertion {
    private const val OPENING = "([{\"'“‘«»„‚<"
    private const val LEADING_PUNCT = ".,;:!?)]}%…’”"

    /**
     * @param before text immediately before the cursor (a few chars are enough, ideally >= 3),
     *               or null if unknown (treated as empty field).
     */
    fun prepare(text: String, before: CharSequence?): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        val prev = before?.toString().orEmpty()

        val capitalize = endsSentence(prev)
        val body = if (capitalize) capitalizeFirst(t) else t

        val last = prev.lastOrNull()
        val needSpace = last != null && !last.isWhitespace() &&
            OPENING.indexOf(last) < 0 &&
            LEADING_PUNCT.indexOf(body.first()) < 0
        return if (needSpace) " $body" else body
    }

    /** Previous text ends a sentence: `.`/`!`/`?` optionally followed by whitespace, or a newline. */
    private fun endsSentence(prev: String): Boolean {
        if (prev.isBlank()) return true // only whitespace: start of content
        val trimmed = prev.trimEnd()
        val trailingWs = prev.length - trimmed.length
        if (trailingWs == 0) return false
        if (prev.substring(trimmed.length).contains('\n')) return true
        return trimmed.last() in ".!?…"
    }

    private fun capitalizeFirst(s: String): String {
        val i = s.indexOfFirst { it.isLetter() }
        if (i < 0) return s
        // Do not capitalise if something non-letter/non-quote precedes (e.g. "3 km").
        if (s.substring(0, i).any { it.isDigit() }) return s
        return s.substring(0, i) + s[i].uppercaseChar() + s.substring(i + 1)
    }
}
