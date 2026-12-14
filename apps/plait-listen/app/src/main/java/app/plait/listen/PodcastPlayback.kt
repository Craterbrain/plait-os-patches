package app.plait.listen

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val EPISODE_ID = "app.plait.listen.episode"
private const val SHOW_ID = "app.plait.listen.show"

internal val MediaItem.episodeId: Long? get() = mediaMetadata.extras?.getLong(EPISODE_ID)?.takeIf { it != 0L }
internal val MediaItem.showId: Long? get() = mediaMetadata.extras?.getLong(SHOW_ID)?.takeIf { it != 0L }
internal val MediaItem.isSpoken: Boolean get() = bookId != null || episodeId != null

internal fun PodcastEpisode.mediaItem(show: PodcastShow): MediaItem =
    MediaItem.Builder().setMediaId("podcast:$id").setUri(Uri.parse(localUri ?: audioUrl)).setMediaMetadata(
        MediaMetadata.Builder().setTitle(title).setArtist(show.title).setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
            .setExtras(Bundle().apply {
                putLong(EPISODE_ID, id)
                putLong(SHOW_ID, show.id)
            }).build(),
    ).build()

@UnstableApi
internal class PodcastPlayback(
    private val context: Context,
    private val player: ExoPlayer,
) : Player.Listener {
    private val repository = PodcastRepository.get(context)
    private val abs = ServerRepository.get(context)
    private var closed = false
    private var activeId: Long? = null
    private var listened = false
    private var played = false
    private var lastSaved: Triple<Long, Long, EpisodeState>? = null
    init {
        player.addListener(this)
    }

    fun play(item: MediaItem, offset: Long, speed: Int, silence: Boolean) {
        save()
        listened = false
        played = false
        lastSaved = null
        player.setMediaItem(item, offset)
        activeId = item.episodeId
        player.setSpokenOutput(speed, silence)
        player.shuffleModeEnabled = false
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.prepare()
        player.play()
        loadArtwork(item)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val item = mediaItem ?: return
        val id = item.episodeId ?: return
        if (AbsKey.source(item.localConfiguration?.uri?.toString()) != null) return
        repository.runInBackground { loadChapters(id) }
        if (item.queueBatch != null) {
            if (item.mediaMetadata.artworkUri == null) loadArtwork(item)
            return
        }
        if (!item.smartQueue) return
        val catalog = repository.catalog.value ?: return
        val episode = catalog.episode(id) ?: return
        val offset = episode.position
        if (episode.state != EpisodeState.Played && offset > 0 && player.currentPosition == 0L && player.currentMediaItemIndex >= 0) {
            player.seekTo(player.currentMediaItemIndex, offset)
        }
        if (item.mediaMetadata.artworkUri == null) loadArtwork(item)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) return
        player.currentMediaItem?.episodeId?.let { id -> repository.runInBackground { loadChapters(id) } }
    }

    private fun loadArtwork(item: MediaItem) {
        val id = item.episodeId ?: return
        repository.runInBackground {
            val episode = catalog.value?.episode(id) ?: return@runInBackground
            val show = catalog.value?.show(episode.showId)
            val file = PodcastArtwork.find(context, episode.image, show?.image) ?: return@runInBackground
            val bytes = withContext(Dispatchers.IO) {
                try {
                    file.takeIf { it.length() in 1..256_000 }?.readBytes()
                } catch (_: IOException) {
                    null
                }
            }
            if (closed) return@runInBackground
            val playing = player.currentMediaItem ?: return@runInBackground
            if (playing.episodeId != id || playing.mediaMetadata.artworkUri != null) return@runInBackground
            val metadata = playing.mediaMetadata.buildUpon().setArtworkUri(Uri.fromFile(file))
                .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
            player.replaceMediaItem(player.currentMediaItemIndex, playing.buildUpon().setMediaMetadata(metadata).build())
        }
    }

    fun canonicalOwner(owner: QueueOwner): QueueOwner {
        if (owner.kind != MediaKind.Podcast) return owner
        val id = owner.id.toLongOrNull() ?: return owner
        val canonical = repository.catalog.value?.episode(id)?.id ?: id
        return owner.copy(id = canonical.toString())
    }

    fun applyItemOptions(item: MediaItem) {
        AbsKey.source(item.localConfiguration?.uri?.toString())?.let { (key, _) ->
            val options = abs.showOptions(key.showId)
            player.setSpokenOutput(options.speedStep, options.skipSilence)
            return
        }
        val catalog = repository.catalog.value
        val showId = item.episodeId?.let { catalog?.episode(it)?.showId } ?: item.showId
        val settings = showId?.let { catalog?.show(it)?.settings }
        player.setSpokenOutput(settings?.speedStep ?: item.queuedSpeed, settings?.skipSilence ?: item.queuedSilence)
    }

    fun options(show: Long, speed: Int, silence: Boolean) {
        if (player.currentMediaItem?.showId == show) player.setSpokenOutput(speed, silence)
    }

    fun mark(id: Long, state: EpisodeState) {
        if (player.currentMediaItem?.episodeId == id) {
            // Release the source before a completed download can be deleted.
            listened = false
            played = false
            if (player.mediaItemCount > 1) {
                player.removeMediaItem(player.currentMediaItemIndex)
            } else {
                player.stop()
                player.clearMediaItems()
            }
        }
        persist(id, 0, state)
    }

    fun releaseDownloadedSource(id: Long) {
        val item = player.currentMediaItem ?: return
        if (item.episodeId != id || item.localConfiguration?.uri?.scheme !in setOf("content", "file")) return
        save()
        listened = false
        if (player.mediaItemCount > 1) player.removeMediaItem(player.currentMediaItemIndex)
        else {
            player.stop()
            player.clearMediaItems()
        }
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        val id = old.mediaItem?.episodeId ?: return
        if (AbsKey.source(old.mediaItem?.localConfiguration?.uri?.toString()) != null) return
        if (id == activeId && id != new.mediaItem?.episodeId && listened) {
            val completed = played || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
            persist(id, old.positionMs, if (completed) EpisodeState.Played else EpisodeState.InProgress)
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val id = player.currentMediaItem?.episodeId
        if (id != activeId) {
            activeId = id
            listened = false
            played = false
            lastSaved = null
        }
        if (id == null) return
        if (player.isPlaying) {
            listened = true
            played = false
        }
        if (listened && player.playbackState == Player.STATE_ENDED) played = true
        if (events.containsAny(
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION,
            )
        ) {
            save()
        }
    }

    fun save(complete: () -> Unit = {}) {
        val id = player.currentMediaItem?.episodeId
        if (id == null || id != activeId || !listened || AbsKey.source(player.currentMediaItem?.localConfiguration?.uri?.toString()) != null) {
            complete()
            return
        }
        persist(id, if (played) 0 else player.currentPosition, if (played) EpisodeState.Played else EpisodeState.InProgress, complete)
    }

    private fun persist(id: Long, position: Long, state: EpisodeState, complete: () -> Unit = {}) {
        val next = Triple(id, position, state)
        if (lastSaved == next) {
            complete()
            return
        }
        lastSaved = next
        repository.runInBackground {
            try {
                setProgress(id, position, state)
            } finally {
                complete()
            }
        }
    }

    fun close() {
        closed = true
        save()
        player.removeListener(this)
    }
}
