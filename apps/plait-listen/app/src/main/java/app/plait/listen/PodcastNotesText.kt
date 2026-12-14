package app.plait.listen

/** Remove raw-text sections and inline images before handing bounded notes to Android's HTML reader. */
internal fun podcastNotesHtml(notes: String): String {
    val input = notes.take(128 * 1024)
    return buildString(input.length) {
        var start = 0
        var rawTag: String? = null
        while (start < input.length) {
            val open = input.indexOf('<', start).let { if (it < 0) input.length else it }
            if (rawTag == null) append(input, start, open)
            if (open == input.length) break
            if (input.startsWith("<!--", open)) {
                val end = input.indexOf("-->", open + 4)
                if (end < 0) break
                start = end + 3
                continue
            }
            val closing = input.getOrNull(open + 1) == '/'
            val nameStart = open + if (closing) 2 else 1
            if (nameStart >= input.length) break
            var nameEnd = nameStart
            while (input.getOrNull(nameEnd)?.let { it in 'a'..'z' || it in 'A'..'Z' } == true) nameEnd++
            val name = input.substring(nameStart, nameEnd).lowercase()
            var end = nameEnd
            var quote: Char? = null
            while (end < input.length) {
                val char = input[end]
                if (char == '<' && quote == null || char == '>' && quote == null) break
                if (char == quote) quote = null
                else if (quote == null && (char == '"' || char == '\'')) quote = char
                end++
            }
            if (end == input.length) break
            if (input[end] == '<') {
                start = end
                continue
            }
            if (rawTag != null) {
                if (closing && name == rawTag) rawTag = null
            } else if (!closing && name in setOf("script", "style", "head")) rawTag = name
            else if (name != "img") append(input, open, end + 1)
            start = end + 1
        }
    }
}
