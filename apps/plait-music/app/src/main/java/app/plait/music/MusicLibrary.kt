package app.plait.music

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore.Audio.Albums
import android.provider.MediaStore.Audio.Media
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class Track(
    val uri: Uri,
    val title: String,
    val artist: String?,
    val duration: Long,
    val album: String? = null,
    val albumId: Long = -1,
    /** MediaStore's TRACK: disc × 1000 + track number, 0 when the file has none. */
    val trackNumber: Int = 0,
    /** The file's path (MediaStore DATA), for matching imported playlists and writing exported ones. */
    val path: String? = null,
) {
    val id get() = uri.toString()

    fun mediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setTrackNumber(trackNumber.takeIf { it > 0 }?.rem(1000))
                .build()
        )
        .build()
}

/** Songs that share an album (MediaStore's ALBUM_ID), in disc and track order. */
internal data class Album(val id: Long, val title: String, val artist: String?, val tracks: List<Track>) {
    val key get() = "album:$id"
    val artUri: Uri get() = ContentUris.withAppendedId(Albums.EXTERNAL_CONTENT_URI, id)
}

/** Songs by one artist, album by album. */
internal data class Artist(val name: String, val albums: Int, val tracks: List<Track>) {
    val key get() = "artist:$name"
}

internal data class Library(val tracks: List<Track>) {
    val albums: List<Album> = tracks.filter { it.albumId >= 0 }
        .groupBy { it.albumId }
        .map { (id, songs) ->
            val sorted = songs.sortedWith(albumOrder)
            val artists = songs.mapNotNull { it.artist }.distinct()
            Album(
                id,
                songs.firstNotNullOfOrNull { it.album } ?: "Unknown album",
                when (artists.size) { 0 -> null; 1 -> artists[0]; else -> "Various artists" },
                sorted,
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

    val artists: List<Artist> = tracks.groupBy { it.artist }
        .mapNotNull { (name, songs) ->
            if (name == null) return@mapNotNull null
            Artist(
                name,
                countAlbums(songs.asSequence().map { it.albumId }),
                songs.sortedWith(compareBy<Track, String>(String.CASE_INSENSITIVE_ORDER) { it.album.orEmpty() }.then(albumOrder)),
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    private val byId = tracks.associateBy { it.id }
    fun track(id: String) = byId[id]
    fun album(key: String) = albums.firstOrNull { it.key == key }
    fun artist(key: String) = artists.firstOrNull { it.key == key }

    private companion object {
        val albumOrder = compareBy<Track> { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
    }
}

internal suspend fun readMusic(resolver: ContentResolver): Library =
    withContext(Dispatchers.IO) {
        val collection = Media.getContentUri("external")
        val projection = arrayOf(
            Media._ID, Media.TITLE, Media.ARTIST, Media.DURATION, Media.DISPLAY_NAME,
            Media.ALBUM, Media.ALBUM_ID, Media.TRACK, Media.DATA,
        )
        val cursor = resolver.query(
            collection, projection, "${Media.IS_MUSIC} != 0", null,
            "${Media.TITLE} COLLATE NOCASE, ${Media._ID}"
        ) ?: error("Music library unavailable")
        cursor.use {
            val scanContext = coroutineContext
            Library(buildList {
                while (cursor.moveToNext()) {
                    scanContext.ensureActive()
                    add(Track(
                        ContentUris.withAppendedId(collection, cursor.getLong(0)),
                        cursor.getString(1)?.takeIf(String::isNotBlank)
                            ?: cursor.getString(4)?.substringBeforeLast('.') ?: "Untitled track",
                        cursor.getString(2).knownMetadata(),
                        cursor.getLong(3),
                        cursor.getString(5).knownMetadata(),
                        if (cursor.isNull(6)) -1 else cursor.getLong(6),
                        cursor.getInt(7),
                        cursor.getString(8),
                    ))
                }
            })
        }
    }

internal fun elapsedTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
    }
}

internal fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

internal fun String?.knownMetadata() = this?.takeIf { it.isNotBlank() && it != "<unknown>" }

internal fun countAlbums(ids: Sequence<Long>) = ids.filter { it >= 0 }.distinct().count()
