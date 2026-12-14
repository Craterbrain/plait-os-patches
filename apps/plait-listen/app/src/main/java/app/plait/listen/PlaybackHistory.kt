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
    private val player: Player,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val removeCallbacks: (Runnable) -> Unit,
    private val saveHistory: (String, HistoryEvent, Long) -> Unit,
    private val onPlay: (String, Long) -> Unit,
) : Player.Listener {
    constructor(
        context: Context,
        player: Player,
        handler: Handler,
        onPlay: (String, Long) -> Unit = { _, _ -> },
    ) : this(player, { tick, delay -> handler.postDelayed(tick, delay) }, handler::removeCallbacks,
        historyWriter(context), onPlay)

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
        trackChanged(mediaItem?.takeIf { !it.isSpoken }?.mediaId, manual)
    }

    internal fun trackChanged(id: String?, manual: Boolean) {
        record(listening.leave(departurePosition, manual))
        trackId = id
        resetListening()
    }

    private var departurePosition = 0L

    override fun onEvents(player: Player, events: Player.Events) = updatePlayback()

    internal fun updatePlayback() {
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
        removeCallbacks(tick)
        if (trackId != null && player.isPlaying) postDelayed(tick, 1_000)
    }

    fun close() {
        if (!needsAnchor) sample(player.currentPosition)
        removeCallbacks(tick)
        player.removeListener(this)
    }

    private fun record(event: HistoryEvent?, playbackPosition: Long = departurePosition) {
        val id = trackId ?: return
        if (event == null) return
        if (event == HistoryEvent.Play) onPlay(id, playbackPosition)
        saveHistory(id, event, System.currentTimeMillis())
    }

    private companion object {
        val writer = Executors.newSingleThreadExecutor()

        fun historyWriter(context: Context): (String, HistoryEvent, Long) -> Unit {
            val database = ListenDatabase.get(context)
            return { id, event, at ->
                writer.execute {
                    try {
                        database.recordHistory(id, event, at)
                    } catch (e: SQLiteException) {
                        Log.e("PlaybackHistory", "Could not save listening history", e)
                    }
                }
            }
        }
    }
}
