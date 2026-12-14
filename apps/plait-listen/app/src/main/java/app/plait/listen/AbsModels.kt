package app.plait.listen

import org.json.JSONObject
import org.json.JSONArray
import java.net.URI
import kotlin.math.roundToLong

internal data class AbsTrack(val path: String, val offset: Long, val duration: Long, val mime: String)
internal data class AbsChapter(val title: String, val part: Int, val start: Long, val end: Long?)
internal data class AbsLibrary(val id: String, val name: String, val podcast: Boolean)
internal data class AbsKey(val server: String, val item: String, val episode: String? = null) {
    val bookId get() = "abs:$server:$item"
    val stable get() = "$server:$item:${episode.orEmpty()}"
    val showId get() = podcastId("abs-show", bookId)
    val episodeId get() = podcastId("abs-episode", stable)
    fun uri(track: String) = "abs://$server/${absEncode(item)}/${episode?.let(::absEncode) ?: "_"}/$track"

    companion object {
        fun source(value: String?): Pair<AbsKey, String>? {
            if (value?.startsWith("abs://") != true) return null
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            val path = uri.path.removePrefix("/").split('/')
            if (path.size != 3) return null
            return AbsKey(host, path[0], path[1].takeUnless { it == "_" }) to path[2]
        }
    }
}

internal data class AbsItem(
    val key: AbsKey, val library: String, val title: String, val author: String?, val narrator: String?,
    val series: String?, val genre: String?, val year: Int?, val description: String,
    val hasCover: Boolean, val tracks: List<AbsTrack>, val chapters: List<AbsChapter>, val published: Long? = null,
) {
    val duration get() = tracks.maxOfOrNull { it.offset + it.duration } ?: 0
    fun part(position: Long): Pair<Int, Long> {
        val index = tracks.indexOfLast { it.offset <= position }.coerceAtLeast(0)
        return index to (position - (tracks.getOrNull(index)?.offset ?: 0)).coerceAtLeast(0)
    }
}

internal data class AbsCatalog(val books: List<AbsItem>, val shows: List<AbsItem>, val episodes: List<AbsItem>)

internal fun AbsLibrary(json: JSONObject) = AbsLibrary(json.getString("id"), json.getString("name"), json.optString("mediaType") == "podcast")
internal fun JSONObject.absText(key: String) = opt(key)?.let { it as? String }?.takeIf(String::isNotBlank)

internal fun absTracks(array: JSONArray?): List<AbsTrack> {
    if (array == null || array.length() > 20_000) return emptyList()
    val maxMediaMillis = Long.MAX_VALUE / 1_000
    return array.objects().mapNotNull { row ->
        val path = row.absText("contentUrl")?.takeIf { it.length <= 8192 } ?: return@mapNotNull null
        val offset = absMillis(row.optDouble("startOffset", 0.0))
        val duration = absMillis(row.optDouble("duration"))
        if (offset > maxMediaMillis || duration > maxMediaMillis - offset) return@mapNotNull null
        AbsTrack(path, offset, duration, row.optString("mimeType"))
    }.sortedBy(AbsTrack::offset)
}

internal fun absChapters(array: JSONArray?, tracks: List<AbsTrack>): List<AbsChapter> {
    if (tracks.isEmpty() || array == null || array.length() > 20_000) return emptyList()
    return array.objects().mapNotNull { row ->
        val start = row.optDouble("start").takeIf { it.isFinite() && it >= 0 }?.let(::absMillis) ?: return@mapNotNull null
        var low = 0
        var high = tracks.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (tracks[mid].offset <= start) low = mid + 1 else high = mid
        }
        val index = low - 1
        val track = tracks.getOrNull(index) ?: return@mapNotNull null
        val local = start - track.offset
        if (local >= track.duration) return@mapNotNull null
        val end = absMillis(row.optDouble("end")).takeIf { it > start }?.minus(track.offset)?.coerceAtMost(track.duration)
        AbsChapter(row.absText("title")?.take(4096) ?: "Chapter", index, local, end)
    }.distinctBy { it.part to it.start }.sortedWith(compareBy(AbsChapter::part, AbsChapter::start))
}

internal fun absCatalog(server: String, rows: List<JSONObject>): AbsCatalog {
    val books = mutableListOf<AbsItem>()
    val shows = mutableListOf<AbsItem>()
    val episodes = mutableListOf<AbsItem>()
    for (row in rows) {
        val id = row.absText("id") ?: continue
        val media = row.optJSONObject("media") ?: continue
        val tags = media.optJSONObject("metadata") ?: continue
        val key = AbsKey(server, id)
        val tracks = absTracks(media.optJSONArray("tracks"))
        val item = AbsItem(key, row.optString("libraryId"), tags.absText("title") ?: "Untitled",
            tags.absText("authorName") ?: tags.absText("author"), tags.absText("narratorName"), tags.absText("seriesName"),
            tags.optJSONArray("genres")?.optString(0)?.takeIf(String::isNotBlank), tags.absText("publishedYear")?.toIntOrNull(),
            tags.absText("descriptionPlain") ?: tags.absText("description").orEmpty(), media.absText("coverPath") != null,
            tracks, absChapters(media.optJSONArray("chapters"), tracks))
        if (row.optString("mediaType") == "podcast") {
            shows.add(item)
            for (episode in media.optJSONArray("episodes")?.objects().orEmpty()) {
                val episodeId = episode.absText("id") ?: continue
                val source = episode.optJSONObject("audioTrack") ?: continue
                val audio = absTracks(JSONArray().put(source))
                if (audio.isEmpty()) continue
                episodes.add(item.copy(key = key.copy(episode = episodeId), title = episode.absText("title") ?: "Untitled episode",
                    description = episode.absText("description").orEmpty(), tracks = audio,
                    chapters = absChapters(episode.optJSONArray("chapters"), audio),
                    published = episode.optLong("publishedAt").takeIf { it > 0 }))
            }
        } else if (tracks.isNotEmpty()) books.add(item)
    }
    return AbsCatalog(books, shows, episodes)
}

internal data class AbsProgress(val position: Long, val updated: Long, val finished: Boolean) {
    fun json() = JSONObject().put("currentTime", position / 1000.0).put("lastUpdate", updated).put("isFinished", finished)
    companion object {
        fun read(json: JSONObject) = AbsProgress(absMillis(json.optDouble("currentTime")), json.optLong("lastUpdate"),
            json.optBoolean("isFinished"))
    }
}

internal fun absNewest(local: AbsProgress?, remote: AbsProgress?): AbsProgress? =
    if (remote != null && (local == null || remote.updated > local.updated)) remote else local

internal data class AbsOfflineSession(
    val id: String, val item: AbsItem, val started: Long, val progress: AbsProgress, val listened: Long,
) {
    fun payload(device: String) = JSONObject().put("id", id).put("libraryItemId", item.key.item)
        .put("libraryId", item.library).put("episodeId", item.key.episode ?: JSONObject.NULL)
        .put("mediaType", if (item.key.episode == null) "book" else "podcast")
        .put("displayTitle", item.title).put("displayAuthor", item.author.orEmpty()).put("playMethod", 3)
        .put("duration", item.duration / 1000.0).put("currentTime", progress.position / 1000.0)
        .put("startedAt", started).put("updatedAt", progress.updated).put("startTime", 0)
        .put("timeListening", (listened / 1000.0).roundToLong()).put("deviceInfo", absDevice(device))
}
