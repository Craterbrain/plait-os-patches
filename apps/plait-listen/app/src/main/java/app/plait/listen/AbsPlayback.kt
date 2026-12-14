package app.plait.listen

import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@UnstableApi
internal class AbsPlayback(
    private val repository: ServerRepository, private val player: ExoPlayer, private val handler: Handler,
) : Player.Listener {
    private data class Sample(
        val item: AbsItem, val id: String, val started: Long, val progress: AbsProgress,
        val listened: Long, val close: Boolean, val open: Boolean, val record: Boolean,
    )
    private val work = Channel<Sample>(64, BufferOverflow.DROP_OLDEST)
    private val tasks = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var key: AbsKey? = null
    private var track = 0
    private var runId = ""
    private var started = 0L
    private var listened = 0L
    private var since: Long? = null
    private var offloaded = false
    private var hasPlayed = false
    private var requested = false
    private var artworkJob: Job? = null
    private var artworkLoaded: AbsKey? = null
    private var closed = false
    private val tick = Runnable { checkpoint(); armTick() }

    init {
        player.addListener(this)
        tasks.launch {
            var remoteId: String? = null
            var run: String? = null
            var synced = 0L
            var buffered = 0L
            for (sample in work) {
                val item = sample.item
                try {
                    val saved = repository.readProgress(item.key)
                    if (sample.record && (saved == null || saved.updated <= sample.progress.updated)) {
                        repository.saveProgress(item.key, sample.progress)
                    }
                    if (run != sample.id) {
                        run = sample.id
                        remoteId = null
                        synced = 0
                        buffered = 0
                    }
                    var session = remoteId
                    val client = repository.client(item.key.server)
                    if (session == null && sample.open && !sample.close) {
                        client.credentials.maintain()
                        repository.uploadOffline(item.key.server, client)
                        synced = maxOf(synced, buffered)
                        val result = client.play(item.key.item, item.key.episode, repository.device)
                        session = result.getString("id")
                        remoteId = session
                        repository.setProgram(item.key, absTracks(result.optJSONArray("audioTracks")))
                        val remoteStart = absMillis(result.optDouble("currentTime"))
                        if (saved == null && sample.progress.position == 0L && remoteStart > 0) {
                            val activeRun = sample.id
                            val (index, position) = item.part(remoteStart)
                            withContext(Dispatchers.Main.immediate) {
                                if (!closed && runId == activeRun && key == item.key && player.currentPosition < 1_000) {
                                    player.queueItems().indexOfFirst { source(it) == (item.key to index.toString()) }
                                        .takeIf { it >= 0 }?.let { player.seekTo(it, position) }
                                }
                            }
                        }
                    }
                    if (session != null) {
                        if (sample.record && (saved == null || saved.updated <= sample.progress.updated)) {
                            client.sync(session, sample.progress.position, item.duration, (sample.listened - synced).coerceAtLeast(0), sample.close)
                            synced = sample.listened
                        } else if (sample.close) client.closeSession(session)
                        if (sample.close) {
                            remoteId = null
                            repository.setProgram(item.key, null)
                        }
                    } else if (sample.listened > synced) {
                        repository.saveOffline(AbsOfflineSession(sample.id, item, sample.started, sample.progress, sample.listened - synced))
                    }
                } catch (_: Exception) {
                    if (sample.record && sample.listened > synced) runCatching {
                        repository.saveOffline(AbsOfflineSession(sample.id, item, sample.started, sample.progress, sample.listened - synced))
                        buffered = sample.listened
                    }
                    remoteId = null
                    repository.setProgram(item.key, null)
                }
            }
        }
    }

    private fun source(item: MediaItem?) = AbsKey.source(item?.localConfiguration?.uri?.toString())

    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        val oldSource = source(old.mediaItem) ?: return
        if (oldSource.first != key || !requested && !hasPlayed) return
        val next = source(new.mediaItem)?.first
        if (next != oldSource.first) {
            val lastPart = repository.item(oldSource.first)?.tracks?.lastIndex == track
            submit(old.positionMs, close = true, finished = lastPart && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
            key = null
            since = null
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val next = source(mediaItem)
        if (key != next?.first) {
            key = next?.first
            runId = UUID.randomUUID().toString()
            started = System.currentTimeMillis()
            listened = 0
            since = null
            hasPlayed = false
            requested = false
        }
        track = next?.second?.toIntOrNull() ?: 0
        val target = key ?: return
        if (artworkLoaded != target || player.mediaMetadata.artworkData == null) {
            artworkLoaded = target
            val index = player.currentMediaItemIndex
            artworkJob?.cancel()
            artworkJob = tasks.launch {
                val file = repository.cover(target) ?: return@launch
                val art = runCatching { file.takeIf { it.length() <= 512_000 }?.readBytes() }.getOrNull()
                withContext(Dispatchers.Main.immediate) {
                    if (closed || player.currentMediaItemIndex != index || source(player.currentMediaItem)?.first != target) return@withContext
                    val active = player.currentMediaItem ?: return@withContext
                    val updated = active.mediaMetadata.buildUpon().setArtworkUri(Uri.fromFile(file))
                        .setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
                    player.replaceMediaItem(index, active.buildUpon().setMediaMetadata(updated).build())
                }
            }
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (key == null) return
        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
            if (player.isPlaying) hasPlayed = true
            val stop = player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE
            if (player.playWhenReady && !stop && !requested) {
                requested = true
                submit(player.currentPosition)
            } else if (hasPlayed || (stop && requested)) {
                submit(player.currentPosition, close = stop, finished = player.playbackState == Player.STATE_ENDED)
            }
            if (stop && (requested || hasPlayed)) {
                since = null
                hasPlayed = false
                requested = false
                runId = UUID.randomUUID().toString()
                started = System.currentTimeMillis()
                listened = 0
            }
            armTick()
        }
    }

    private fun submit(offset: Long, close: Boolean = false, finished: Boolean = false) {
        val item = key?.let(repository::item) ?: return
        val now = SystemClock.elapsedRealtime()
        since?.let { listened += (now - it).coerceAtLeast(0) }
        since = now.takeIf { player.isPlaying && !close }
        val position = ((item.tracks.getOrNull(track)?.offset ?: 0L) + offset).coerceIn(0, item.duration)
        work.trySend(Sample(item, runId, started, AbsProgress(position, System.currentTimeMillis(), finished),
            listened, close, player.playWhenReady, hasPlayed))
    }

    fun checkpoint() {
        if (hasPlayed) submit(player.currentPosition)
    }

    fun offload(active: Boolean) {
        if (offloaded == active) return
        offloaded = active
        armTick()
    }

    private fun armTick() {
        handler.removeCallbacks(tick)
        if (key != null && player.isPlaying && !offloaded) handler.postDelayed(tick, 15_000)
    }

    fun close() {
        if (closed) return
        closed = true
        if (hasPlayed || requested) submit(player.currentPosition, close = true)
        handler.removeCallbacks(tick)
        player.removeListener(this)
        artworkJob?.cancel()
        work.close()
    }
}
