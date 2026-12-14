package app.plait.listen

import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.roundToLong

internal enum class SponsorCategory(val title: String, val label: String, val api: String, val default: Boolean = false) {
    Sponsor("Sponsor", "Sponsor", "sponsor", true),
    SelfPromotion("Unpaid/Self Promotion", "Self-promotion", "selfpromo", true),
    Interaction("Interaction Reminder", "Interaction reminder", "interaction", true),
    Intro("Intermission/Intro Animation", "Intro / intermission", "intro"),
    Credits("Endcards/Credits", "Endcards / credits", "outro"),
    Preview("Preview/Recap", "Preview / recap", "preview"),
    Filler("Filler Tangent", "Filler", "filler"),
    NonMusic("Non-Music Section", "Non-music", "music_offtopic");

    companion object {
        fun chapter(title: String): SponsorCategory? {
            val name = title.trim().let { if (it.startsWith('[') && it.endsWith(']')) it.substring(1, it.lastIndex).trim() else it }
            return entries.firstOrNull { it.title.equals(name, ignoreCase = true) }
        }
    }
}

internal data class SponsorSegment(val start: Long, val end: Long, val category: SponsorCategory)
internal data class SponsorLookup(val segments: List<SponsorSegment> = emptyList(), val differentDuration: Boolean = false)

internal fun markedSponsors(chapters: List<Chapter>, duration: Long, categories: Set<SponsorCategory>): List<SponsorSegment> {
    val sorted = chapters.sortedBy { it.start }
    return sorted.mapIndexedNotNull { index, chapter ->
        val category = SponsorCategory.chapter(chapter.title)?.takeIf { it in categories } ?: return@mapIndexedNotNull null
        val end = (chapter.end ?: sorted.getOrNull(index + 1)?.start ?: duration).coerceAtMost(duration)
        SponsorSegment(chapter.start, end, category).takeIf { it.start >= 0 && it.start < it.end }
    }
}

internal fun mergeSponsors(input: List<SponsorSegment>): List<SponsorSegment> {
    val result = mutableListOf<SponsorSegment>()
    for (segment in input.sortedBy { it.start }) {
        val previous = result.lastOrNull()
        if (previous != null && segment.start < previous.end) {
            val category = if (segment.category == SponsorCategory.Sponsor) segment.category else previous.category
            result[result.lastIndex] = previous.copy(end = maxOf(previous.end, segment.end), category = category)
        } else result.add(segment)
    }
    return result
}

internal class SponsorSkipSession {
    private val exempt = mutableListOf<SponsorSegment>()
    fun unskip(segment: SponsorSegment) { exempt.add(segment) }
    fun next(segments: List<SponsorSegment>, position: Long): SponsorSegment? = segments.firstOrNull { segment ->
        segment.end > position && exempt.none { it.start < segment.end && segment.start < it.end }
    }
}

internal val youtubeVideoPattern = Regex("[A-Za-z0-9_-]{11}")
private val youtubeUrlPattern = Regex("(?i)https?://[^\\s<>\\u0000\"']+")
private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
internal fun youtubeVideoId(value: String): String? = youtubeUrlPattern.findAll(value).firstNotNullOfOrNull { match ->
    val url = runCatching { URI(match.value.trimEnd(')', ']', '.', ',')) }.getOrNull() ?: return@firstNotNullOfOrNull null
    val path = url.path.orEmpty().split('/').filter(String::isNotEmpty)
    val host = url.host?.lowercase()
    val id = when {
        host == "youtu.be" -> path.singleOrNull()
        host in youtubeHosts && path == listOf("watch") -> url.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.substring(2)
        host in youtubeHosts && path.size == 2 && path[0] == "shorts" -> path[1]
        else -> null
    }
    id?.takeIf(youtubeVideoPattern::matches)
}

internal fun youtubeSourceId(tags: List<String>, filename: String?): String? =
    tags.firstNotNullOfOrNull(::youtubeVideoId)
        ?: Regex("\\[([A-Za-z0-9_-]{11})]").findAll(filename.orEmpty()).lastOrNull()?.groupValues?.get(1)

internal fun sponsorPrefix(videoId: String): String =
    MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray()).take(2).joinToString("") { "%02x".format(it) }

internal fun sponsorRequest(videoId: String): String {
    val categories = URLEncoder.encode(JSONArray(SponsorCategory.entries.map { it.api }).toString(), "UTF-8")
    return "https://sponsor.ajay.app/api/skipSegments/${sponsorPrefix(videoId)}?categories=$categories&actionTypes=%5B%22skip%22%5D"
}

internal fun parseSponsorResponse(bytes: ByteArray, video: String, duration: Long): SponsorLookup {
    if (bytes.size > MAX_CHAPTER_BYTES || !boundedJson(bytes)) return SponsorLookup()
    val rows = runCatching { JSONArray(bytes.toString(Charsets.UTF_8)) }.getOrNull() ?: return SponsorLookup()
    fun millis(seconds: Double): Long? = seconds.takeIf { it.isFinite() && it >= 0 && it < Long.MAX_VALUE / 1000.0 }
        ?.let { (it * 1000).roundToLong() }
    var different = false
    val segments = buildList {
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            if (row.optString("videoID") != video) continue
            val entries = row.optJSONArray("segments") ?: continue
            for (i in 0 until entries.length()) {
                val item = entries.optJSONObject(i) ?: continue
                if (item.optString("actionType") != "skip") continue
                val category = SponsorCategory.entries.firstOrNull { it.api == item.optString("category") } ?: continue
                val pair = item.optJSONArray("segment") ?: continue
                val start = millis(pair.optDouble(0)) ?: continue
                val end = millis(pair.optDouble(1)) ?: continue
                val sourceDuration = millis(item.optDouble("videoDuration"))?.takeIf { it > 0 } ?: continue
                if (abs(sourceDuration - duration) > 2_000) {
                    different = true
                    continue
                }
                if (start < end && start < duration) add(SponsorSegment(start, end.coerceAtMost(duration), category))
            }
        }
    }
    return SponsorLookup(segments, different)
}
