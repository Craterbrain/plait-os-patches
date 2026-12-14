package app.plait.listen

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Handler
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.util.concurrent.Executors

/** Samples the service player, including playback started or skipped from system controls. */
internal class PlaybackHistory(
    context: Context,
    private val player: Player,
    private val handler: Handler,
    private val onPlay: (String, Long) -> Unit = { _, _ -> },
) : Player.Listener {
    private val database = ListenDatabase.get(context)
    private var trackId: String? = null
    private var listening = TrackListening()
    private var duration = 0L
    private var position = 0L
    private var wasPlaying = false
    private var needsAnchor = true
    private val tick = Runnable {
        sample(player.currentPosition)
        schedule()
    }

    init {
        player.addListener(this)
    }

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        // Use the position before the jump. A seek never adds its jump distance to listening time.
        if (!needsAnchor) sample(old.positionMs)
        position = new.positionMs
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val manual = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
        record(listening.leave(departurePosition, manual))
        trackId = mediaItem?.takeIf { !it.isSpoken }?.mediaId
        resetListening()
    }

    private var departurePosition = 0L

    override fun onEvents(player: Player, events: Player.Events) {
        if (player.duration > 0) duration = player.duration
        if (!needsAnchor) sample(player.currentPosition)
        position = player.currentPosition
        wasPlaying = player.isPlaying
        needsAnchor = false
        if (player.playbackState == Player.STATE_ENDED) resetListening()
        schedule()
    }

    fun checkpoint() {
        if (!needsAnchor) sample(player.currentPosition)
    }

    private fun sample(at: Long) {
        if (wasPlaying) record(listening.listen(at - position, duration), at)
        position = at
        departurePosition = at
    }

    private fun resetListening() {
        listening = TrackListening()
        duration = 0
        departurePosition = 0
        needsAnchor = true
    }

    private fun schedule() {
        handler.removeCallbacks(tick)
        if (player.isPlaying) handler.postDelayed(tick, 1_000)
    }

    fun close() {
        if (!needsAnchor) sample(player.currentPosition)
        handler.removeCallbacks(tick)
        player.removeListener(this)
    }

    private fun record(event: HistoryEvent?, playbackPosition: Long = departurePosition) {
        val id = trackId ?: return
        if (event == null) return
        if (event == HistoryEvent.Play) onPlay(id, playbackPosition)
        val at = System.currentTimeMillis()
        writer.execute {
            try {
                database.recordHistory(id, event, at)
            } catch (e: SQLiteException) {
                Log.e("PlaybackHistory", "Could not save listening history", e)
            }
        }
    }

    private companion object {
        val writer = Executors.newSingleThreadExecutor()
    }
}
