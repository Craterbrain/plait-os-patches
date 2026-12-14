package app.plait.listen

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DETAILS_SOURCE = "app.plait.listen.fileDetails"

internal fun detailsArtUri(path: String): Uri = Uri.fromFile(File(path))

/** The full scan permits safe moved-file matching for queued items, including a queue outliving the activity. */
internal object DetailsFiles {
    @Volatile var current: List<MediaFingerprint> = emptyList()
}

internal fun MediaItem.withDetails(source: DetailsSource, tags: TrackMetadata): MediaItem {
    val cover = tags.art?.let(::detailsArtUri) ?: source.baseCover?.let(Uri::parse)
    val previous = mediaMetadata
    val extras = if (previous.extras?.containsKey(DETAILS_SOURCE) == true) previous.extras else {
        Bundle(previous.extras ?: Bundle.EMPTY).apply {
            putBundle(DETAILS_SOURCE, Bundle().apply {
                putString("id", source.file.id)
                putString("path", source.file.path)
                source.file.size?.let { putLong("size", it) }
                putLong("duration", source.file.duration)
                putString("tags", DetailsJson.encode(source.tags))
                putString("title", source.displayTitle)
                putString("cover", source.baseCover)
            })
        }
    }
    val built = previous.buildUpon().setTitle(tags.title ?: source.displayTitle)
        .setArtist(tags.artist).setAlbumTitle(tags.album).setAlbumArtist(tags.albumArtist)
        .setGenre(tags.genre).setRecordingYear(tags.year).setReleaseYear(tags.year)
        .setTrackNumber(tags.track).setTotalTrackCount(tags.tracks)
        .setDiscNumber(tags.disc).setTotalDiscCount(tags.discs)
        .setArtworkUri(cover).setExtras(extras)
        .apply { if (previous.artworkUri != cover) setArtworkData(null, null) }.build()
    return if (built == previous && previous.extras?.containsKey(DETAILS_SOURCE) == true) this
    else buildUpon().setMediaMetadata(built).build()
}

private fun MediaItem.detailsSource(): DetailsSource? {
    val bundle = mediaMetadata.extras?.getBundle(DETAILS_SOURCE) ?: return null
    return DetailsSource(
        MediaFingerprint(bundle.getString("id") ?: return null, bundle.getString("path"),
            bundle.getLong("size").takeIf { it > 0 }, bundle.getLong("duration")),
        DetailsJson.decode(bundle.getString("tags") ?: return null),
        bundle.getString("title") ?: return null, bundle.getString("cover"),
    )
}

@UnstableApi
internal class DetailsPlayback(private val context: Context, private val player: ExoPlayer) : Player.Listener {
    private val db = ListenDatabase.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var artJob: Job? = null
    private var lastArtId: String? = null
    private var lastArtIndex = -1

    init {
        player.addListener(this)
        scope.launch {
            db.detailsChanges.collectLatest {
                try {
                    refresh()
                } catch (e: android.database.sqlite.SQLiteException) {
                    android.util.Log.w("AppleDetails", "Could not refresh playback metadata", e)
                }
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem?.mediaId != lastArtId) {
            // Keep large artwork bytes on the active item, while the rest of the queue uses its local URI.
            val old = lastArtIndex
            val previous = if (old in 0 until player.mediaItemCount) player.getMediaItemAt(old) else null
            val id = lastArtId
            lastArtId = null
            lastArtIndex = -1
            if (previous != null && previous.mediaId == id && previous.mediaMetadata.artworkData != null) {
                val metadata = previous.mediaMetadata.buildUpon().setArtworkData(null, null).build()
                player.replaceMediaItem(old, previous.buildUpon().setMediaMetadata(metadata).build())
            }
        }
        hydrate(mediaItem)
    }

    private suspend fun refresh() {
        val original = List(player.mediaItemCount, player::getMediaItemAt)
        if (original.isEmpty()) return
        val updated = withContext(Dispatchers.IO) {
            val savedPaths = savedAudioPaths(context)
            val items = original.map { item ->
                item.detailsSource()?.let { source ->
                    if (source.file.path !in savedPaths) source else source.withWrittenFileTags(context)
                }
            }
            val files = (items.mapNotNull { it?.file } + DetailsFiles.current).distinctBy { it.id }
            val matches = FingerprintMatches(DetailsStore(db).rows(), files)
            original.zip(items) { item, source ->
                if (source == null) item else {
                    val tags = source.tags.merged(matches.find(source.file)?.values)
                    val book = item.bookId?.let { BookCoverStore.read(context, it) }
                    item.withDetails(source, tags.copy(art = book?.custom ?: book?.apple ?: tags.art))
                }
            }
        }
        for (i in original.indices) {
            if (updated[i] !== original[i] && i < player.mediaItemCount && player.getMediaItemAt(i) == original[i]) {
                player.replaceMediaItem(i, updated[i])
            }
        }
        hydrate(player.currentMediaItem)
    }

    private fun DetailsSource.withWrittenFileTags(context: Context): DetailsSource {
        // Keep the original source snapshot in the media item, while re-reading the current file on every change.
        val uri = Uri.parse(file.id)
        return try {
            val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0 }
            val written = AudioTagFormat.forPath(file.path)?.readTags(context.contentResolver, uri)
            copy(file = file.copy(size = size ?: file.size), tags = tags.merged(written))
        } catch (_: IOException) {
            this
        } catch (_: SecurityException) {
            this
        }
    }

    private fun bookArtworkBytes(uri: Uri, embedded: Boolean): ByteArray? =
        if (!embedded) BookCoverStore.sessionArtwork(context, uri, embedded = false)
        else runCatching { BookCoverStore.sessionArtwork(context, uri, embedded = true) }.getOrNull()
            ?: BookCoverStore.sessionArtwork(context, uri, embedded = false)

    private fun hydrate(item: MediaItem?) {
        artJob?.cancel()
        val uri = item?.mediaMetadata?.artworkUri?.takeIf { it.scheme == "file" || it.scheme == "musicserver" || item.bookId != null } ?: return
        if (item.mediaMetadata.artworkData != null || (uri.scheme != "musicserver" && item.detailsSource() == null)) return
        artJob = scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    if (uri.scheme == "musicserver") {
                        MusicKey.from(uri.toString())?.let { ServerRepository.get(context).musicCover(it) }
                            ?.takeIf { it.length() in 1..256_000 }?.readBytes()
                    } else if (uri.scheme == "file") {
                        uri.path?.let(::File)?.takeIf { it.length() in 1..256_000 }?.readBytes()
                            ?: if (item.bookId != null) bookArtworkBytes(uri, embedded = false) else null
                    } else if (item.bookId != null) bookArtworkBytes(uri, embedded = true) else null
                } catch (_: IOException) {
                    null
                } catch (_: RuntimeException) {
                    null
                }
            } ?: return@launch
            val current = player.currentMediaItem ?: return@launch
            if (current.mediaId != item.mediaId || current.mediaMetadata.artworkUri != uri ||
                current.mediaMetadata.artworkData != null) return@launch
            val metadata = current.mediaMetadata.buildUpon()
                .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            lastArtId = current.mediaId
            lastArtIndex = player.currentMediaItemIndex
            player.replaceMediaItem(lastArtIndex, current.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    fun close() {
        player.removeListener(this)
        scope.cancel()
    }
}
