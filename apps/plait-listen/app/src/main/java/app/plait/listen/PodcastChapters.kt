package app.plait.listen

import java.io.IOException
import java.util.Locale
import kotlin.math.roundToLong
import org.json.JSONException
import org.json.JSONObject

internal const val MAX_CHAPTER_BYTES = 2 * 1024 * 1024
internal const val PODCAST_CHAPTERS_MIME = "application/json+chapters"
private const val MAX_CHAPTERS = 4096

internal fun normalizeEpisodeChapters(input: List<Chapter>, duration: Long?, ordered: Boolean = false): List<Chapter> {
    val limit = duration?.takeIf { it > 0 } ?: Long.MAX_VALUE
    val bounded = input.asSequence().filter { it.start >= 0 }.map {
        val start = it.start.coerceAtMost(limit)
        it.copy(start = start, end = it.end?.coerceAtMost(limit)?.takeIf { end -> end > start })
    }
    val entries = if (ordered) bounded else bounded.sortedBy { it.start }
    return entries.distinctBy { it.start }.take(MAX_CHAPTERS).mapIndexed { index, chapter ->
        chapter.copy(title = chapter.title.trim().take(512).ifEmpty { "Chapter ${index + 1}" })
    }.toList()
}

internal fun parsePodcastChapters(bytes: ByteArray, base: String, duration: Long?): List<Chapter> {
    if (bytes.size > MAX_CHAPTER_BYTES || !boundedJson(bytes)) return emptyList()
    val entries = try {
        JSONObject(bytes.toString(Charsets.UTF_8)).optJSONArray("chapters") ?: return emptyList()
    } catch (_: JSONException) {
        return emptyList()
    }
    fun seconds(row: JSONObject, key: String): Long? =
        row.optDouble(key).takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE / 1000.0 }
            ?.let { (it * 1000).roundToLong() }
    val chapters = buildList {
        for (i in 0 until entries.length()) {
            val row = entries.optJSONObject(i) ?: continue
            if (!row.optBoolean("toc", true)) continue
            val start = seconds(row, "startTime") ?: continue
            add(Chapter(0, start, (row.opt("title") as? String).orEmpty(), seconds(row, "endTime"),
                httpUrl(row.opt("img") as? String, base), httpUrl(row.opt("url") as? String, base)))
        }
    }
    return normalizeEpisodeChapters(chapters, duration)
}

// Bound nesting before invoking the platform's recursive JSON reader.
internal fun boundedJson(bytes: ByteArray): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (byte in bytes) {
        val char = byte.toInt().toChar()
        if (quoted) {
            if (escaped) escaped = false
            else if (char == '\\') escaped = true
            else if (char == '"') quoted = false
        } else when (char) {
            '"' -> quoted = true
            '\'', '/', '#' -> return false // Reject lenient JSON strings and comments before recursive parsing.
            '{', '[' -> if (++depth > 32) return false
            '}', ']' -> if (--depth < 0) return false
        }
    }
    return depth == 0 && !quoted
}

private val vorbisChapterKey = Regex("CHAPTER([0-9]{1,8})(NAME|URL)?")
private val vorbisTime = Regex("([0-9]{1,8}):([0-5][0-9]):([0-5][0-9])(?:\\.([0-9]{1,9}))?")

private fun vorbisChapterTime(value: String): Long? {
    val (hour, minute, second, fraction) = vorbisTime.matchEntire(value.trim())?.destructured ?: return null
    return hour.toLong() * 3_600_000 + minute.toLong() * 60_000 + second.toLong() * 1_000 +
        fraction.take(3).padEnd(3, '0').toLong()
}

internal fun parseVorbisChapters(entries: List<ByteArray>, duration: Long?): List<Chapter> {
    val markers = linkedMapOf<String, Long>()
    val titles = mutableMapOf<String, String>()
    val links = mutableMapOf<String, String>()
    for (entry in entries) {
        val equal = entry.indexOf('='.code.toByte())
        if (equal !in 1..24) continue
        val key = String(entry, 0, equal, Charsets.US_ASCII).uppercase(Locale.ROOT)
        val match = vorbisChapterKey.matchEntire(key) ?: continue
        val (id, field) = match.destructured
        val value = String(entry, equal + 1, entry.size - equal - 1, Charsets.UTF_8)
        when (field) {
            "NAME" -> titles.putIfAbsent(id, value)
            "URL" -> httpUrl(value)?.let { links.putIfAbsent(id, it) }
            else -> vorbisChapterTime(value)?.let { markers.putIfAbsent(id, it) }
        }
    }
    return normalizeEpisodeChapters(markers.map { (id, start) ->
        Chapter(0, start, titles[id].orEmpty(), link = links[id])
    }, duration)
}

/** Providers are lazy so lower priority sources are read only when all earlier sources are empty. */
internal suspend fun firstEpisodeChapters(vararg sources: suspend () -> List<Chapter>): List<Chapter> {
    for (source in sources) {
        val chapters = try { source() } catch (_: IOException) { emptyList() }
        if (chapters.isNotEmpty()) return chapters
    }
    return emptyList()
}
