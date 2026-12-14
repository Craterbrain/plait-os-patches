package app.plait.listen

import android.os.Handler
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.util.UUID

internal class MusicPlaybackReports(private val repository: ServerRepository, private val player: Player, private val handler: Handler) :
    Player.Listener {
    private var key: MusicKey? = null
    private var session = ""
    private var started = false
    private var departed: MusicReportContext? = null
    private var offloaded = false
    private var position = 0L
    private var tickScheduled = false
    private val tick = Runnable { tickScheduled = false; checkpoint(); schedule() }

    init { player.addListener(this) }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        position = old.positionMs
        if (MusicKey.from(old.mediaItem?.mediaId) != MusicKey.from(new.mediaItem?.mediaId)) stop()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        stop()
        key = MusicKey.from(mediaItem?.mediaId)
        session = UUID.randomUUID().toString()
        position = player.currentPosition
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (key == null) return
        position = player.currentPosition
        if (player.isPlaying && !started) {
            started = true
            send(PlayReport.Start)
        } else if (started && (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED)) {
            stop()
        } else if (started && events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) {
            checkpoint()
        }
        schedule()
    }

    fun played(trackId: String, playbackPosition: Long) {
        val played = MusicKey.from(trackId) ?: return
        val active = key?.let { MusicReportContext(it, session, !player.playWhenReady) }
        val report = playedMusicReport(played, playbackPosition, active, departed) ?: return
        repository.reportMusic(played.server, report)
    }

    fun checkpoint() {
        if (started) {
            position = player.currentPosition
            send(PlayReport.Progress)
        }
    }

    fun offload(active: Boolean) {
        if (offloaded == active) return
        offloaded = active
        schedule()
    }

    private fun send(action: PlayReport) {
        val track = key ?: return
        repository.reportMusic(track.server, MusicReport(track.id, action, position, !player.playWhenReady, session))
    }

    private fun schedule() {
        if (started && player.isPlaying && !offloaded) {
            if (!tickScheduled) {
                tickScheduled = true
                handler.postDelayed(tick, 30_000)
            }
        } else {
            handler.removeCallbacks(tick)
            tickScheduled = false
        }
    }

    private fun stop() {
        if (!started) return
        key?.let { departed = MusicReportContext(it, session, !player.playWhenReady) }
        send(PlayReport.Stop)
        started = false
    }

    fun close() {
        position = player.currentPosition
        stop()
        handler.removeCallbacks(tick)
        player.removeListener(this)
    }
}
