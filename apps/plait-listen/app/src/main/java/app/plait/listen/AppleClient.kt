package app.plait.listen

import android.content.Context
import android.net.Network
import android.os.SystemClock
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object AppleSettings {
    private fun preferences(context: Context) = context.getSharedPreferences("appleDetails", Context.MODE_PRIVATE)
    fun country(context: Context): String = preferences(context).getString("country", "US") ?: "US"
    fun setCountry(context: Context, country: String) = preferences(context).edit().putString("country", country).apply()
    fun automatic(context: Context): Boolean = preferences(context).getBoolean("automatic", false)
    fun setAutomatic(context: Context, enabled: Boolean) =
        preferences(context).edit().putBoolean("automatic", enabled).apply()
}

internal class AppleClient(context: Context, private val network: Network? = null) {
    private val store = DetailsStore(ListenDatabase.get(context))
    private val country = AppleSettings.country(context)

    suspend fun search(entity: AppleEntity, query: String): List<AppleCandidate> {
        if (query.isBlank()) return emptyList()
        val term = URLEncoder.encode(query.trim().take(512), "UTF-8")
        val media = when (entity) {
            AppleEntity.Book -> "&media=audiobook"
            AppleEntity.Ebook -> "&media=ebook"
            AppleEntity.Podcast -> "&media=podcast"
            else -> "&media=music"
        }
        val limit = if (entity == AppleEntity.Podcast) 20 else 10
        return parseAppleCandidates(request("/search?term=$term&entity=${entity.key}$media&country=$country&limit=$limit"), entity)
    }

    suspend fun lookup(entity: AppleEntity, id: Long): AppleCandidate? =
        parseAppleCandidates(request("/lookup?id=$id&country=$country"), entity).firstOrNull { it.id == id }

    suspend fun withAlbumDetails(candidate: AppleCandidate): AppleCandidate {
        val id = candidate.collectionId ?: return candidate
        val metadata = candidate.metadata
        if (metadata.albumArtist != null && metadata.tracks != null) return candidate
        val album = lookup(AppleEntity.Album, id)?.metadata ?: return candidate
        return candidate.copy(metadata = metadata.copy(
            albumArtist = metadata.albumArtist ?: album.albumArtist,
            tracks = metadata.tracks ?: album.tracks,
        ))
    }

    private suspend fun request(path: String): ByteArray {
        fun now() = System.currentTimeMillis()
        withContext(Dispatchers.IO) { store.cached(path, now()) }?.let { return it }
        return gate.request slot@{ backOff ->
            withContext(Dispatchers.IO) { store.cached(path, now()) }?.let { return@slot it }
            val bytes = try {
                PodcastNetwork.fetch("https://itunes.apple.com$path", network = network, maxBytes = 2 * 1024 * 1024, redirectHost = "itunes.apple.com").bytes
                    ?: throw IOException("Empty Apple response")
            } catch (e: HttpStatus) {
                if (e.code == 403 || e.code == 429) backOff(e.retryAfterMillis)
                throw e
            }
            // Only successful, parseable responses enter the cache.
            withContext(Dispatchers.IO) {
                appleJson(bytes).getJSONArray("results")
                store.remember(path, bytes, now())
            }
            bytes
        }
    }

    private companion object {
        val gate = AppleRateLimiter(SystemClock::elapsedRealtime, { delay(it) })
    }
}

private fun appleImageUrl(input: String?) = httpUrl(input)?.takeIf { it.startsWith("https://") }

private fun appleJson(bytes: ByteArray): JSONObject {
    if (bytes.size > 2 * 1024 * 1024 || !boundedJson(bytes)) throw IOException("Invalid Apple response")
    return JSONObject(bytes.toString(Charsets.UTF_8))
}

internal fun parseAppleCandidates(bytes: ByteArray, entity: AppleEntity): List<AppleCandidate> {
    val array = appleJson(bytes).getJSONArray("results")
    return buildList {
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val kind = row.optString("kind")
            val wrapper = row.optString("wrapperType")
            if (when (entity) {
                    AppleEntity.Song -> kind != "song"
                    AppleEntity.Album -> wrapper != "collection" || row.optString("collectionType") != "Album"
                    AppleEntity.Book -> wrapper != "audiobook" && kind != "audiobook"
                    AppleEntity.Ebook -> kind !in setOf("ebook", "book") && wrapper != "ebook"
                    AppleEntity.Podcast -> kind != "podcast"
                }) continue
            fun text(key: String) = if (row.isNull(key)) null else row.optString(key).trim().takeIf(String::isNotEmpty)
            fun positive(key: String) = row.optInt(key).takeIf { it > 0 }
            val artist = text("artistName")
            val collection = text("collectionName")
            val album = entity == AppleEntity.Album
            val title = when (entity) {
                AppleEntity.Album -> null
                AppleEntity.Book -> collection ?: text("trackName")
                AppleEntity.Ebook -> text("trackName") ?: collection
                else -> text("trackName") ?: collection
            }
            if (title == null && collection == null) continue
            val image = appleImageUrl(text("artworkUrl600")) ?: appleImageUrl(text("artworkUrl100"))?.replace(Regex("/\\d+x\\d+(?=[a-z]*\\.)"), "/600x600")
            val advisory = appleAdvisory(text("trackExplicitness") ?: text("collectionExplicitness"))
                .takeUnless { album }
            val releaseDate = text("releaseDate")
            add(AppleCandidate(
                (if (album || entity == AppleEntity.Book) row.optLong("collectionId") else row.optLong("trackId"))
                    .takeIf { it > 0 } ?: row.optLong("trackId").takeIf { it > 0 },
                TrackMetadata(
                    title = title, artist = artist.takeUnless { album }, album = collection.takeUnless { entity == AppleEntity.Book },
                    albumArtist = if (album) artist else text("collectionArtistName") ?: text("albumArtistName"),
                    releaseDate = releaseDate, genre = text("primaryGenreName"),
                    year = releaseDate?.take(4)?.toIntOrNull()?.takeIf { it > 0 },
                    track = positive("trackNumber"), tracks = positive("trackCount"),
                    disc = positive("discNumber"), discs = positive("discCount"), explicit = advisory?.let { it == 1 }, advisory = advisory,
                ),
                row.optLong("trackTimeMillis").takeIf { it > 0 },
                image, httpUrl(text("feedUrl")),
                row.optLong("collectionId").takeIf { it > 0 },
            ))
        }
    }
}
