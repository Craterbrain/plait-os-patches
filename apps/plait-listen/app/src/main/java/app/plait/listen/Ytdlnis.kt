package app.plait.listen

import android.content.Context
import android.content.Intent
import java.net.URI
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal const val YTDLNIS_PACKAGE = "com.deniscerri.ytdl"
private const val YTDLNIS_ACTIVITY = "com.deniscerri.ytdl.receiver.ShareActivity"
internal const val YTDLNIS_HOUR = 3_600_000L
private const val WEEK = 7 * 24 * YTDLNIS_HOUR
private val channelPattern = Regex("UC[A-Za-z0-9_-]{22}")
private val handlePattern = Regex("@[\\p{L}\\p{N}_.-]{1,100}")
private val legacyChannelName = Regex("[\\p{L}\\p{N}_.-]{1,100}")

internal fun channelReference(value: String): String? {
    val input = value.trim()
    if (channelPattern.matches(input) || handlePattern.matches(input)) return input
    val address = if (input.startsWith("www.youtube.com/") || input.startsWith("youtube.com/")) "https://$input" else input
    val url = runCatching { URI(address) }.getOrNull() ?: return null
    if (url.scheme !in setOf("https", "http") || url.host?.lowercase() !in setOf("youtube.com", "www.youtube.com", "m.youtube.com")) return null
    val path = url.path.orEmpty().split('/').filter(String::isNotBlank)
    return when {
        path.firstOrNull() == "channel" -> path.getOrNull(1)?.takeIf(channelPattern::matches)
        path.firstOrNull() in setOf("c", "user") ->
            path.getOrNull(1)?.takeIf { it != "." && it != ".." && legacyChannelName.matches(it) }?.let { "${path[0]}/$it" }
        else -> path.firstOrNull()?.takeIf(handlePattern::matches)
    }
}

internal fun parseChannelId(page: String): String? {
    val attr = Regex("""(?<![\w:-])([\w:-]++)\s*+=\s*+(?:"([^"]*)"|'([^']*)')""")
    return Regex("""<meta\b[^<>]{0,4096}>""", RegexOption.IGNORE_CASE).findAll(page).firstNotNullOfOrNull { tag ->
        val fields = attr.findAll(tag.value).associate { it.groupValues[1].lowercase() to it.groupValues.drop(2).firstOrNull(String::isNotEmpty).orEmpty() }
        fields["content"]?.takeIf { fields["itemprop"].equals("channelId", true) && channelPattern.matches(it) }
    }
}

internal data class YouTubeVideo(val id: String, val title: String, val published: Long)

private val episodeNumber = Regex("""(?i)(?:^\s*(\d{1,5})\s*[-–—:]|\b(?:episode|ep|part)\.?\s*#?\s*(\d{1,5})\b|#(\d{1,5})\b)""")
private val dateTokens = Regex("""\b(?:\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[/.-]\d{1,2}[/.-]\d{2,4})\b""")
private fun stripShow(title: String, show: String): String {
    if (show.isBlank()) return title
    val article = if (show.startsWith("the ", true)) "" else "(?:the\\s+)?"
    val label = Regex("""(?i)^\s*$article${Regex.escape(show)}(?:\s*[:|–—-]\s*|\s+|$)""")
    return title.replaceFirst(label, "")
}

private fun numberInTitle(title: String) = episodeNumber.find(title.replace(dateTokens, " "))?.groupValues?.drop(1)?.firstNotNullOfOrNull(String::toIntOrNull)

private fun dateInTitle(title: String): java.time.LocalDate? {
    val token = dateTokens.find(title)?.value ?: return null
    val fields = token.split('-', '/', '.')
    if (fields.size != 3) return null
    val (a, b, c) = fields.map(String::toInt)
    return runCatching {
        if (fields[0].length == 4) java.time.LocalDate.of(a, b, c)
        else java.time.LocalDate.of(if (c < 100) 2000 + c else c, a, b)
    }.getOrNull()
}

internal fun videoTitle(title: String, show: String): String {
    val stripped = stripShow(title.take(4096), show.take(512))
    val noNumbers = stripped.replace(dateTokens, " ").replace(episodeNumber, " ").replace(Regex("\\s+"), " ")
    val head = noNumbers.trim().split(Regex("""\s+[|–—]\s+|\|"""), limit = 2).first()
    val bare = podcastName(head.replace(Regex("""\bepisode\b""", RegexOption.IGNORE_CASE), " "))
    val showWords = podcastName(show.take(512))
    return if (showWords.isBlank()) bare else bare.replace(Regex("(^| )${Regex.escape(showWords)}(?= |$)"), " ").trim()
        .replace(Regex(" +"), " ")
}

internal fun matchYouTubeVideos(title: String, show: String, number: Int?, published: Long?, videos: List<YouTubeVideo>): List<YouTubeVideo> {
    if (published == null) return emptyList()
    val target = videoTitle(title, show)
    val episode = number ?: numberInTitle(stripShow(title.take(4096), show.take(512)))
    val date = dateInTitle(title.take(4096))
    val matches = videos.filter { video ->
        val other = numberInTitle(stripShow(video.title.take(4096), show.take(512)))
        val name = videoTitle(video.title, show)
        val otherDate = dateInTitle(video.title.take(4096))
        abs(published - video.published) <= WEEK && (episode == null || other == null || episode == other) &&
            (date == null || otherDate == null || date == otherDate) &&
            (target.isNotEmpty() && target == name || target.isEmpty() && name.isEmpty() &&
                (episode != null && episode == other || date != null && date == otherDate))
    }.distinctBy(YouTubeVideo::id)
    return matches.sortedBy { abs(it.published - published) }
}

internal suspend fun resolveYouTubeChannel(input: String): String {
    val ref = channelReference(input) ?: throw java.io.IOException("Enter a YouTube channel URL, handle, or channel ID.")
    if (channelPattern.matches(ref)) return ref
    val path = ref.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("%40", "@") }
    val html = PodcastNetwork.fetch("https://www.youtube.com/$path", maxBytes = MAX_CHAPTER_BYTES,
        redirectHost = "www.youtube.com").bytes?.toString(Charsets.UTF_8).orEmpty()
    return withContext(Dispatchers.Default) { parseChannelId(html) }
        ?: throw java.io.IOException("Couldn’t find the channel ID. Try entering the channel ID directly.")
}

internal suspend fun youtubeVideos(channel: String): List<YouTubeVideo> {
    require(channelPattern.matches(channel))
    val url = "https://www.youtube.com/feeds/videos.xml?channel_id=$channel"
    val response = PodcastNetwork.fetch(url, maxBytes = MAX_CHAPTER_BYTES, redirectHost = "www.youtube.com")
    val bytes = response.bytes ?: return emptyList()
    return withContext(Dispatchers.Default) {
        readPodcastFeed(podcastXml(bytes), url, youtube = true).episodes.mapNotNull { episode ->
            val id = youtubeVideoId(episode.audioUrl) ?: return@mapNotNull null
            val date = episode.published ?: return@mapNotNull null
            YouTubeVideo(id, episode.title, date)
        }
    }
}

internal data class YtdlnisRequest(val url: String, val type: String = "audio", val background: Boolean = true) {
    val extras: Map<String, Any> get() = mapOf(Intent.EXTRA_TEXT to url, "TYPE" to type, "BACKGROUND" to background)

    fun intent(): Intent = Intent(Intent.ACTION_SEND).apply {
        setClassName(YTDLNIS_PACKAGE, YTDLNIS_ACTIVITY)
        this.type = "text/plain"
        this@YtdlnisRequest.extras.forEach { (key, value) ->
            when (value) {
                is String -> putExtra(key, value)
                is Boolean -> putExtra(key, value)
            }
        }
    }
}

internal fun ytdlnisRequest(id: String): YtdlnisRequest {
    require(youtubeVideoPattern.matches(id))
    return YtdlnisRequest("https://www.youtube.com/watch?v=$id")
}

internal data class WaitingVideo(val episode: Long, val video: String, val title: String, val sent: Long)

internal fun matchWaitingVideo(candidates: List<WaitingVideo>, youtubeId: String?, title: String, added: Long?): WaitingVideo? {
    val name = podcastName(title)
    return candidates.singleOrNull { candidate ->
        val newFile = added == null || added >= candidate.sent - 2_000
        newFile && if (youtubeId != null) youtubeId == candidate.video
        else added != null && name.isNotEmpty() && name == podcastName(candidate.title)
    }
}

internal object YtdlnisSettings {
    fun prefs(context: Context) = context.getSharedPreferences("ytdlnis", Context.MODE_PRIVATE)
    fun waiting(context: Context, now: Long = System.currentTimeMillis()): List<WaitingVideo> =
        prefs(context).all.entries.mapNotNull { (key, value) ->
            val id = key.removePrefix("waiting:").takeIf { key.startsWith("waiting:") }?.toLongOrNull() ?: return@mapNotNull null
            val data = runCatching { JSONObject(value as String) }.getOrNull() ?: return@mapNotNull null
            val sent = data.optLong("sent")
            if (now - sent !in 0 until YTDLNIS_HOUR) return@mapNotNull null
            WaitingVideo(id, data.optString("video"), data.optString("title"), sent)
        }

    fun links(context: Context, local: List<LocalEpisode>): Map<Long, Long> = with(prefs(context)) {
        local.mapNotNull { file ->
            getLong("file:${file.id}", 0).takeIf { it != 0L }?.let { file.id to it }
        }.toMap()
    }

    suspend fun linkNewFiles(context: Context, files: List<LocalEpisode>) {
        val pending = waiting(context)
        if (pending.isEmpty()) return
        val prefs = prefs(context)
        val matched = mutableSetOf<Long>()
        for (file in files) {
            if (prefs.contains("file:${file.id}")) continue
            val candidates = pending.filter { it.episode !in matched && (file.added == null || file.added >= it.sent - 2_000) }
            if (candidates.isEmpty()) continue
            val id = localYoutubeSource(context, android.net.Uri.parse(file.uri))
            val match = matchWaitingVideo(candidates, id, file.title, file.added) ?: continue
            matched.add(match.episode)
            prefs.edit().putLong("file:${file.id}", match.episode).remove("waiting:${match.episode}").apply()
        }
    }

    fun sent(context: Context, episode: Long, video: YouTubeVideo) {
        prefs(context).edit().putString("waiting:$episode", JSONObject().put("video", video.id)
            .put("title", video.title).put("sent", System.currentTimeMillis()).toString()).apply()
    }
}
