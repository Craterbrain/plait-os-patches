package app.plait.listen

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/** Keeps book progress independent of the music queue and applies settings in the service. */
@UnstableApi
internal class BookPlayback(context: Context, private val player: ExoPlayer) : Player.Listener {
    private val store = BookStore.get(context)
    private var activeId: String? = null
    private var lastPlayed = 0L
    private var finished = false
    private var hasPlayed = false
    init {
        player.addListener(this)
    }

    fun play(items: List<MediaItem>, index: Int, offset: Long, speed: Int, silence: Boolean) {
        save()
        finished = false
        hasPlayed = false
        player.setMediaItems(items, index, offset)
        activeId = items.first().bookId
        player.setSpokenOutput(speed, silence)
        player.shuffleModeEnabled = false
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.prepare()
        player.play()
    }

    fun applyItemOptions(item: MediaItem) {
        val state = store.states.value?.get(item.bookId)
        player.setSpokenOutput(state?.speedStep ?: item.queuedSpeed, state?.skipSilence ?: item.queuedSilence)
    }

    fun options(id: String, speed: Int, silence: Boolean) {
        if (player.currentMediaItem?.bookId == id) player.setSpokenOutput(speed, silence)
        store.setOptions(id, speed, silence)
    }

    fun markFinished(id: String) {
        if (player.currentMediaItem?.bookId == id) {
            finished = true
            player.pause()
            save()
        }
        store.setFinished(id)
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        val item = old.mediaItem ?: return
        val id = item.bookId ?: return
        if (id != activeId || !hasPlayed || id == new.mediaItem?.bookId) return
        val completed = finished || (item.isLastBookPart && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        store.savePosition(id, item.mediaId, old.positionMs, lastPlayed, completed)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val id = player.currentMediaItem?.bookId
        if (id != activeId) {
            activeId = id
            hasPlayed = false
            finished = false
        }
        if (id == null) return
        if (player.isPlaying && (!hasPlayed || events.contains(Player.EVENT_IS_PLAYING_CHANGED))) {
            lastPlayed = System.currentTimeMillis()
            finished = false
            hasPlayed = true
        }
        if (hasPlayed && player.playbackState == Player.STATE_ENDED && player.currentMediaItem?.isLastBookPart == true) finished = true
        if (events.containsAny(
                Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
            )
        ) {
            save()
        }
    }

    fun save(complete: () -> Unit = {}) {
        val item = player.currentMediaItem
        val id = item?.bookId
        if (item == null || id == null || id != activeId || !hasPlayed) {
            complete()
            return
        }
        store.savePosition(id, item.mediaId, player.currentPosition, lastPlayed, finished, complete)
    }

    fun close() {
        save()
        player.removeListener(this)
    }
}


@UnstableApi
internal fun ExoPlayer.setSpokenOutput(speed: Int, silence: Boolean) {
    playbackParameters = PlaybackParameters(speed / 10f)
    skipSilenceEnabled = silence
}

@UnstableApi
internal fun ExoPlayer.restoreMusicOutput() {
    playbackParameters = PlaybackParameters.DEFAULT
    skipSilenceEnabled = false
}
