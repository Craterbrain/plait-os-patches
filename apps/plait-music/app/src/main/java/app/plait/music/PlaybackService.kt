package app.plait.music

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.edit
import androidx.core.os.BundleCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@UnstableApi
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var exo: ExoPlayer
    private val handler = Handler(Looper.getMainLooper())
    private var sleepAt = 0L
    private val sleepTick = Runnable { sleepStep() }
    private var fadeLock: PowerManager.WakeLock? = null

    companion object {
        private val offloadState = MutableStateFlow(false)
        internal val offloadActive = offloadState.asStateFlow()

        private val sleepState = MutableStateFlow<SleepTimer>(SleepTimer.Off)
        /** The sleep timer, for the player screen (same process). */
        internal val sleepTimer = sleepState.asStateFlow()

        /** Sets the sleep timer: extra [SLEEP_MINUTES] (0 turns it off, [SLEEP_END_OF_SONG] at the end of this song). */
        internal val SLEEP = SessionCommand("app.plait.music.SLEEP", Bundle.EMPTY)
        internal const val SLEEP_MINUTES = "minutes"
        internal const val SLEEP_END_OF_SONG = -1

        /** Adds extra [ENQUEUE_ITEMS] (MediaItem bundles) after this song ([ENQUEUE_NEXT] true) or at the end. */
        internal val ENQUEUE = SessionCommand("app.plait.music.ENQUEUE", Bundle.EMPTY)
        internal const val ENQUEUE_ITEMS = "items"
        internal const val ENQUEUE_NEXT = "next"

        /** The last seconds of a timed sleep fade the music out instead of cutting it. */
        private const val FADE_MS = 10_000L

        /** The running service, for [SleepAlarmReceiver] (same process). */
        @Volatile internal var running: PlaybackService? = null
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exo = player
        running = this
        val modes = getSharedPreferences("playback", Context.MODE_PRIVATE)
        player.shuffleModeEnabled = modes.getBoolean("shuffle", false)
        player.repeatMode = modes.getInt("repeat", Player.REPEAT_MODE_OFF)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_IMAGE, true)
            .setAudioOffloadPreferences(
                AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                    .build()
            )
            .build()

        var offloadedOutput = false
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig,
            ) {
                offloadedOutput = audioTrackConfig.offload
                offloadState.value = offloadedOutput && player.isPlaying
            }
        })
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                offloadState.value = offloadedOutput && isPlaying
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                modes.edit { putBoolean("shuffle", shuffleModeEnabled) }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                modes.edit { putInt("repeat", repeatMode) }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // "End of song" paused at the song's end: the timer is done
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                    sleepState.value == SleepTimer.EndOfSong
                ) {
                    setSleep(0)
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                val queueChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
                if (queueChanged && player.mediaItemCount == 0) {
                    ResumePoint.clear(this@PlaybackService)
                } else if (queueChanged || events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                    )
                ) {
                    ResumePoint.save(this@PlaybackService, player)
                }
                if (queueChanged) ResumePoint.saveQueue(this@PlaybackService, player)
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                    player.playbackState == Player.STATE_ENDED && sleepState.value == SleepTimer.EndOfSong
                ) {
                    player.pause()
                    setSleep(0)
                }
            }
        })

        val openPlayer = PendingIntent.getActivity(
            this, 0, Intent(this, MusicActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply {
            setSmallIcon(app.plait.design.R.drawable.ps_music)
        })
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openPlayer)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    if (controller.packageName != packageName) return super.onConnect(session, controller)
                    return MediaSession.ConnectionResult.AcceptedResultBuilder()
                        .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                        .setAvailableSessionCommands(
                            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SLEEP).add(ENQUEUE).build()
                        )
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        SLEEP.customAction -> setSleep(args.getInt(SLEEP_MINUTES, 0))
                        ENQUEUE.customAction -> {
                            val items = BundleCompat.getParcelableArrayList(args, ENQUEUE_ITEMS, Bundle::class.java)
                                ?.map { MediaItem.fromBundle(it, MediaLibraryInfo.INTERFACE_VERSION) }
                            if (items.isNullOrEmpty() || items.any { it.localConfiguration == null }) {
                                return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                            }
                            enqueue(items, args.getBoolean(ENQUEUE_NEXT))
                        }
                        else -> return super.onCustomCommand(session, controller, customCommand, args)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
                    if (controller.packageName == packageName) {
                        ResumePoint.save(this@PlaybackService, player)
                    }
                }
            })
            .build()
    }

    /**
     * Puts [items] after the current song or at the end of the queue, in both the queue and the shuffle order: a plain
     * add would land at a random place in the shuffle order, so "Play next" would not play next with shuffle on.
     */
    private fun enqueue(items: List<MediaItem>, next: Boolean) {
        if (exo.currentMediaItem == null) {
            exo.setMediaItems(items)
            exo.prepare()
            exo.play()
            return
        }
        val timeline = exo.currentTimeline
        val order = buildList {
            var i = timeline.getFirstWindowIndex(true)
            while (i != C.INDEX_UNSET && size < timeline.windowCount) {
                add(i)
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
            }
        }
        val current = exo.currentMediaItemIndex
        val at = if (next) current + 1 else exo.mediaItemCount
        exo.addMediaItems(at, items)
        val n = items.size
        if (order.size != exo.mediaItemCount - n) return // the order could not be read: keep ExoPlayer's
        val shuffled = shuffledOrderAfterInsert(order, at, n, if (next) current else null)
        exo.setShuffleOrder(DefaultShuffleOrder(shuffled, SystemClock.elapsedRealtime()))
    }

    private fun sleepAlarm() = PendingIntent.getBroadcast(
        this, 0, Intent(this, SleepAlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * The timer's Handler only runs while the CPU does, and with hardware offload (HDC) ExoPlayer lets the CPU sleep
     * between buffers: so an alarm wakes the phone when the fade should start, and a wake lock holds it for the fade.
     */
    private fun scheduleSleepAlarm(at: Long) {
        val alarms = getSystemService(AlarmManager::class.java)
        val operation = sleepAlarm()
        if (alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
                return
            } catch (_: SecurityException) {
                // Exact-alarm access can be revoked after the check.
            }
        }
        alarms.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, 15_000, operation)
    }

    private fun releaseFadeLock() {
        fadeLock?.takeIf { it.isHeld }?.release()
        fadeLock = null
    }

    /** The alarm went off: hold the CPU awake through the fade and run the timer now. */
    internal fun onSleepAlarm() {
        if (sleepState.value !is SleepTimer.At || sleepAt - SystemClock.elapsedRealtime() > FADE_MS) return
        if (fadeLock == null) {
            fadeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlaitMusic:sleepFade")
                .apply { acquire(FADE_MS + 15_000) }
        }
        handler.removeCallbacks(sleepTick)
        sleepStep()
    }

    private fun setSleep(minutes: Int) {
        handler.removeCallbacks(sleepTick)
        getSystemService(AlarmManager::class.java).cancel(sleepAlarm())
        releaseFadeLock()
        exo.volume = 1f
        exo.pauseAtEndOfMediaItems = minutes == SLEEP_END_OF_SONG
        when {
            minutes == SLEEP_END_OF_SONG -> sleepState.value = SleepTimer.EndOfSong
            minutes > 0 -> {
                sleepAt = SystemClock.elapsedRealtime() + minutes * 60_000L
                sleepState.value = SleepTimer.At(sleepAt)
                scheduleSleepAlarm(sleepAt - FADE_MS)
                sleepStep()
            }
            else -> sleepState.value = SleepTimer.Off
        }
    }

    private fun sleepStep() {
        val left = sleepAt - SystemClock.elapsedRealtime()
        when {
            left <= 0 -> {
                exo.pause()
                setSleep(0)
            }
            left <= FADE_MS -> {
                exo.volume = left.toFloat() / FADE_MS
                handler.postDelayed(sleepTick, 200)
            }
            else -> handler.postDelayed(sleepTick, left - FADE_MS)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        ResumePoint.save(this, session.player)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(sleepTick)
        getSystemService(AlarmManager::class.java).cancel(sleepAlarm())
        releaseFadeLock()
        if (running === this) running = null
        sleepState.value = SleepTimer.Off
        ResumePoint.save(this, session.player)
        session.release()
        exo.release()
        offloadState.value = false
        super.onDestroy()
    }
}

/** Wakes the sleep timer (see [PlaybackService.scheduleSleepAlarm]); a stale alarm with no service does nothing. */
@UnstableApi
class SleepAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PlaybackService.running?.onSleepAlarm()
    }
}

internal sealed interface SleepTimer {
    data object Off : SleepTimer
    data object EndOfSong : SleepTimer
    /** Ends at this SystemClock.elapsedRealtime(). */
    data class At(val endsAt: Long) : SleepTimer
}

internal fun shuffledOrderAfterInsert(order: List<Int>, at: Int, count: Int, after: Int?): IntArray {
    val shuffled = order.map { if (it >= at) it + count else it }.toMutableList()
    // The added songs keep their own order, together, right after this song (or last).
    val insertAt = if (after == null) shuffled.size else shuffled.indexOf(after) + 1
    shuffled.addAll(insertAt, (at until at + count).toList())
    return shuffled.toIntArray()
}
