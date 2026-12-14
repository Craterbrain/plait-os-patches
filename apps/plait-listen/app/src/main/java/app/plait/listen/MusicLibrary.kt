package app.plait.listen

import android.content.Context
import android.content.ContentUris
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ext.SdkExtensions
import android.provider.MediaStore.Audio.Albums
import android.provider.MediaStore.Audio.Media
import android.util.Log
import androidx.media3.common.MediaItem
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class Track(
    val uri: Uri,
    val metadata: TrackMetadata,
    val duration: Long,
    val albumId: Long = -1,
    val size: Long? = null,
    val displayTitle: String = "Untitled track",
    val fileMetadata: TrackMetadata = metadata,
    val overrideId: String? = null,
    val albumKey: String? = albumId.takeIf { it > 0 }?.let { "album:$it" },
    /** The file's path (MediaStore DATA), for matching imported playlists and writing exported ones. */
    val path: String? = null,
    val dateAdded: Long = 0,
    val composer: String? = null,
    val format: String? = null,
    val folder: String? = null,
    val bitrate: Long? = null,
    val sampleRate: Long? = null,
    val modified: Long? = null,
    val remoteMusic: MusicSource? = null,
    val alsoOn: List<MusicSource> = emptyList(),
) {
    val id = uri.toString()
    val title get() = metadata.title ?: displayTitle
    val fingerprint get() = MediaFingerprint(id, path, size, duration)
    val detailsSource get() = DetailsSource(fingerprint, fileMetadata, displayTitle)
    val coverUri get() = metadata.art?.let(::detailsArtUri)
        ?: remoteMusic?.let { Uri.parse(it.key.art(it.row.cover ?: it.key.id)) } ?: uri
    val trackNumber get() = metadata.track ?: 0
    val artist get() = metadata.artist
    val album get() = metadata.album

    val filterItem = FilterItem(
        FilterText(mapOf(
            TextField.Title to title, TextField.Source to (remoteMusic?.serverName ?: "This device"), TextField.Artist to metadata.artist,
            TextField.Album to metadata.album, TextField.AlbumArtist to metadata.albumArtist,
            TextField.Genre to metadata.genre, TextField.Author to metadata.author,
            TextField.Composer to composer, TextField.Format to format, TextField.Folder to folder,
        )),
        kind = MediaKind.Music,
        downloaded = remoteMusic?.downloaded ?: true,
        sources = listOfNotNull(remoteMusic?.serverName ?: "This device") + alsoOn.map(MusicSource::serverName),
        year = metadata.year?.toLong(),
        added = dateAdded.takeIf { it > 0 },
        duration = duration.takeIf { it > 0 },
        explicit = metadata.explicit == true,
        albumKey = albumKey,
        numbers = buildMap {
            metadata.track?.let { put(NumberField.TrackNumber, it.toLong()) }
            metadata.disc?.let { put(NumberField.DiscNumber, it.toLong()) }
            releaseDateMillis(metadata)?.let { put(NumberField.ReleaseDate, it) }
            bitrate?.let { put(NumberField.Bitrate, it) }
            sampleRate?.let { put(NumberField.SampleRate, it) }
            this@Track.size?.let { put(NumberField.FileSize, it) }
            modified?.let { put(NumberField.Modified, it) }
        },
    )

    fun mediaItem(): MediaItem {
        val builder = MediaItem.Builder().setMediaId(id).setUri(uri)
        if (remoteMusic == null) return builder.build().withDetails(detailsSource, metadata)
        return builder.setMediaMetadata(androidx.media3.common.MediaMetadata.Builder()
            .setTitle(title).setArtist(artist).setAlbumTitle(album).setAlbumArtist(metadata.albumArtist)
            .setGenre(metadata.genre).setTrackNumber(metadata.track).setDiscNumber(metadata.disc).setArtworkUri(coverUri)
            .setMediaType(androidx.media3.common.MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()
    }
}

/** Songs grouped by their effective album, preserving the MediaStore artwork for unchanged albums. */
internal data class Album(val key: String, val title: String, val artist: String?, val tracks: List<Track>) {
    val artUri: Uri? get() = tracks.firstNotNullOfOrNull { it.metadata.art }?.let(::detailsArtUri)
        ?: tracks.firstOrNull()?.albumId?.takeIf { it > 0 }
            ?.let { ContentUris.withAppendedId(Albums.EXTERNAL_CONTENT_URI, it) }
        ?: tracks.firstOrNull { it.remoteMusic != null }?.coverUri
}

/** Songs by one artist, album by album. */
internal data class Artist(val name: String, val albums: Int, val tracks: List<Track>) {
    val key get() = "artist:$name"
}

internal data class Library(val tracks: List<Track>, val alternate: List<Track> = emptyList()) {
    val albums: List<Album> = tracks.filter { it.albumKey != null }
        .groupBy { it.albumKey!! }
        .map { (id, songs) ->
            val sorted = songs.sortedWith(albumOrder)
            val artists = songs.mapNotNull { it.metadata.albumArtist ?: it.artist }.distinct()
            Album(
                id, songs.firstNotNullOfOrNull { it.album } ?: "Unknown album",
                when (artists.size) { 0 -> null; 1 -> artists[0]; else -> "Various artists" },
                sorted,
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

    val artists: List<Artist> = tracks.filter { it.artist != null }
        .groupBy { it.artist!! }
        .map { (name, songs) ->
            Artist(
                name,
                songs.map { it.albumKey }.distinct().size,
                songs.sortedWith(compareBy<Track, String>(String.CASE_INSENSITIVE_ORDER) { it.album.orEmpty() }.then(albumOrder)),
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    private val byId = (alternate + tracks).associateBy { it.id }
    fun track(id: String) = byId[id]
    fun album(key: String) = albums.firstOrNull { it.key == key }
    fun artist(key: String) = artists.firstOrNull { it.key == key }

    private companion object {
        val albumOrder = compareBy<Track> { it.metadata.disc ?: 1 }
            .thenBy { it.metadata.track ?: Int.MAX_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
    }
}

/** Podcast downloads live under the app-specific Podcasts directory on any external volume. */
internal fun isPodcastDownload(path: String?, directories: List<String>): Boolean =
    path != null && directories.any { path.startsWith(it, ignoreCase = true) }

// SAMPLERATE is a string constant exposed by T extension 15.
@android.annotation.SuppressLint("InlinedApi")
private fun sampleRateColumn(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 15
    ) Media.SAMPLERATE else null

internal suspend fun readMusic(context: Context, podcastFolders: PodcastFolders? = PodcastFolderStore.read(context)): Library =
    withContext(Dispatchers.IO) {
        val downloadDirectories = context.getExternalFilesDirs(Environment.DIRECTORY_PODCASTS)
            .filterNotNull().map { it.absolutePath.trimEnd('/') + "/" }
        val collection = Media.getContentUri("external")
        val coreColumns = arrayOf(
            Media._ID, Media.TITLE, Media.ARTIST, Media.DURATION, Media.DISPLAY_NAME,
            Media.ALBUM, Media.ALBUM_ID, Media.TRACK, Media.DATA, Media.DATE_ADDED, Media.SIZE,
        )
        val sampleRateColumn = sampleRateColumn()
        val optionalColumns = arrayOf(Media.ALBUM_ARTIST, Media.GENRE, Media.YEAR, Media.AUTHOR,
            Media.CD_TRACK_NUMBER, Media.DISC_NUMBER, Media.COMPOSER, Media.MIME_TYPE, Media.RELATIVE_PATH,
            Media.BITRATE, Media.DATE_MODIFIED, Media.DATE_TAKEN) + listOfNotNull(sampleRateColumn).toTypedArray()
        fun query(columns: Array<String>) = context.contentResolver.query(
            collection, columns,
            "${Media.IS_MUSIC} != 0 AND ${Media.IS_AUDIOBOOK} = 0 AND ${Media.IS_PODCAST} = 0", null,
            "${Media.TITLE} COLLATE NOCASE, ${Media._ID}"
        )
        val cursor = try {
            query(coreColumns + optionalColumns)
        } catch (e: IllegalArgumentException) {
            // A media provider can omit optional metadata columns.
            Log.w("MusicLibrary", "Optional MediaStore columns unavailable", e)
            val supported = optionalColumns.filter { column ->
                try {
                    context.contentResolver.query(collection, arrayOf(column), "0", null, null)?.use { true } ?: false
                } catch (_: IllegalArgumentException) {
                    false
                }
            }
            query(coreColumns + supported)
        } ?: error("Music library unavailable")
        val writtenPaths = savedAudioPaths(context)
        val tracks = cursor.use {
            val scanContext = coroutineContext
            buildList {
                while (cursor.moveToNext()) {
                    scanContext.ensureActive()
                    val path = cursor.getString(8)
                    if (isPodcastDownload(path, downloadDirectories)) continue
                    fun tag(column: Int) = if (column < cursor.columnCount) {
                        cursor.getString(column)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                    } else null
                    fun optional(column: String) = cursor.getColumnIndex(column).takeIf { it >= 0 }?.let(::tag)
                    val number = cursor.getInt(7).coerceAtLeast(0)
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                    val tags = TrackMetadata(
                            title = tag(1), artist = tag(2), album = tag(5), albumArtist = optional(Media.ALBUM_ARTIST),
                            genre = optional(Media.GENRE), year = optional(Media.YEAR)?.toIntOrNull()?.takeIf { it in 1..9999 }, author = optional(Media.AUTHOR),
                            track = optional(Media.CD_TRACK_NUMBER)?.tagNumber() ?: (number % 1000).takeIf { it > 0 },
                            tracks = optional(Media.CD_TRACK_NUMBER)?.tagTotal(),
                            disc = optional(Media.DISC_NUMBER)?.tagNumber() ?: (number / 1000).takeIf { it > 0 },
                            discs = optional(Media.DISC_NUMBER)?.tagTotal(),
                            releaseDate = optional(Media.DATE_TAKEN)?.toLongOrNull()?.takeIf { it > 0 }
                                ?.let { java.time.Instant.ofEpochMilli(it).toString() },
                        )
                    val fileTags = if (path in writtenPaths) {
                        tags.merged(runCatching {
                            AudioTagFormat.forPath(path)?.readTags(context.contentResolver, uri)
                        }.getOrNull())
                    } else tags
                    add(Track(
                        uri = uri, metadata = fileTags,
                        duration = cursor.getLong(3),
                        albumId = if (cursor.isNull(6)) -1 else cursor.getLong(6),
                        size = cursor.getLong(10).takeIf { it > 0 },
                        displayTitle = tag(4)?.substringBeforeLast('.') ?: "Untitled track",
                        path = path,
                        dateAdded = cursor.getLong(9) * 1000,
                        composer = optional(Media.COMPOSER),
                        format = audioFormat(tag(4), optional(Media.MIME_TYPE)),
                        folder = optional(Media.RELATIVE_PATH)?.trimEnd('/'),
                        bitrate = optional(Media.BITRATE)?.toLongOrNull()?.takeIf { it > 0 },
                        sampleRate = sampleRateColumn?.let(::optional)?.toLongOrNull()?.takeIf { it > 0 },
                        modified = optional(Media.DATE_MODIFIED)?.toLongOrNull()?.takeIf { it > 0 }?.times(1000),
                    ))
                }
            }
        }
        val podcastPaths = podcastTreePaths(context, podcastFolders?.folders.orEmpty().filter { it.tree }.map { it.value })
        val music = if (podcastFolders == null) tracks else tracks.filterNot { podcastFolders.excludesMusic(it, podcastPaths) }
        val scanContext = coroutineContext
        try {
            ListenDatabase.get(context).recordDatesAdded(music) { scanContext.ensureActive() }
        } catch (e: SQLiteException) {
            Log.e("MusicLibrary", "Could not save dates added", e)
        }
        Library(music)
    }

private fun String.tagNumber() = substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
private fun String.tagTotal() = substringAfter('/', "").trim().toIntOrNull()?.takeIf { it > 0 }

internal fun Library.withOverrides(matches: FingerprintMatches): Library {
    fun identity(tags: TrackMetadata) = tags.album?.let { album ->
        normalizeSearch(album) + "\u001f" + normalizeSearch(tags.albumArtist.orEmpty())
    }
    val aliases = tracks.mapNotNull { track ->
        val id = identity(track.fileMetadata)
        if (track.albumKey == null || id == null) null else id to track.albumKey
    }.groupBy({ it.first }, { it.second }).mapValues { (_, keys) -> keys.distinct().singleOrNull() }
    var changed = false
    val merged = tracks.map { track ->
        val override = matches.find(track.fingerprint) ?: return@map track
        val tags = track.fileMetadata.merged(override.values)
        val identity = identity(tags)
        val group = if (identity == identity(track.fileMetadata)) track.albumKey
        else identity?.let { aliases[it] ?: "album:override:$it" }
        changed = true
        track.copy(metadata = tags, albumKey = group, overrideId = override.source.id)
    }
    return if (changed) Library(merged) else this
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
