package app.plait.listen

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.BundleListRetriever
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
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
    private lateinit var history: PlaybackHistory
    private lateinit var books: BookPlayback
    private lateinit var podcasts: PodcastPlayback
    private lateinit var musicReports: MusicPlaybackReports
    private lateinit var absPlayback: AbsPlayback
    private lateinit var sponsors: SponsorPlayback
    private lateinit var details: DetailsPlayback
    private var chapterStop: PlayerMessage? = null
    private var chapterPause: Runnable? = null
    private var chapterWakeLock: PowerManager.WakeLock? = null
    private var chapterArm = 0L
    private var chapterBoundary: ChapterBoundary? = null
    private data class ChapterBoundary(val itemIndex: Int, val itemId: String, val end: Long?)
    private var offloadedOutput = false
    private lateinit var spokenCheckpoints: SpokenCheckpointScheduler
    private val spokenTick = Runnable { spokenCheckpoints.tick() }
    private val handler = Handler(Looper.getMainLooper())
    private var restoringQueue = false
    private var queueMoveUndo: QueueMoveUndo? = null

    private data class QueueMoveUndo(
        val batch: String,
        val afterMove: List<QueueItemRef>,
        val originalOrder: List<Int>,
        val movedIndices: Set<Int>,
        val originalShuffle: List<Int>,
    )
    private var sleepAt = 0L
    private val sleepTick = Runnable { sleepStep() }
    private var fadeLock: PowerManager.WakeLock? = null

    companion object {
        private val sponsorState = MutableStateFlow(SponsorDisplay())
        internal val sponsorDisplay = sponsorState.asStateFlow()

        private val offloadState = MutableStateFlow(false)
        internal val offloadActive = offloadState.asStateFlow()

        private val sleepState = MutableStateFlow<SleepTimer>(SleepTimer.Off)
        /** The sleep timer, for the player screen (same process). */
        internal val sleepTimer = sleepState.asStateFlow()

        /** Sets the sleep timer: extra [SLEEP_MINUTES] (0 turns it off, [SLEEP_END_OF_SONG] at the end of this song). */
        internal val SLEEP = SessionCommand("app.plait.listen.SLEEP", Bundle.EMPTY)
        internal const val SLEEP_MINUTES = "minutes"
        internal const val SLEEP_END_OF_SONG = -1
        internal const val SLEEP_END_OF_CHAPTER = -2

        internal val PLAY_BOOK = SessionCommand("app.plait.listen.PLAY_BOOK", Bundle.EMPTY)
        internal val BOOK_OPTIONS = SessionCommand("app.plait.listen.BOOK_OPTIONS", Bundle.EMPTY)
        internal val PLAY_EPISODE = SessionCommand("app.plait.listen.PLAY_EPISODE", Bundle.EMPTY)
        internal val PODCAST_OPTIONS = SessionCommand("app.plait.listen.PODCAST_OPTIONS", Bundle.EMPTY)
        internal val EPISODE_STATE = SessionCommand("app.plait.listen.EPISODE_STATE", Bundle.EMPTY)
        internal val RELEASE_EPISODE_DOWNLOAD = SessionCommand("app.plait.listen.RELEASE_EPISODE_DOWNLOAD", Bundle.EMPTY)
        internal const val EPISODE_ID = "episodeId"
        internal const val SHOW_ID = "showId"
        internal const val STATE = "state"
        internal val BOOK_FINISHED = SessionCommand("app.plait.listen.BOOK_FINISHED", Bundle.EMPTY)
        internal const val BOOK_ID = "bookId"
        internal const val SPEED_STEP = "speedStep"
        internal const val SKIP_SILENCE = "skipSilence"
        internal const val START_INDEX = "index"
        internal const val START_POSITION = "position"

        /** Adds extra [ENQUEUE_ITEMS] (MediaItem bundles) after this song ([ENQUEUE_NEXT] true) or at the end. */
        internal val ENQUEUE = SessionCommand("app.plait.listen.ENQUEUE", Bundle.EMPTY)
        internal const val ENQUEUE_ITEMS = "items"
        internal const val QUEUE_ITEMS_BINDER = "itemsBinder"
        internal const val ENQUEUE_NEXT = "next"
        internal const val MOVE_QUEUED = "moveQueued"
        internal const val QUEUE_BATCH = "batch"
        internal const val QUEUE_SHUFFLE = "shuffleOrder"
        internal const val QUEUE_REPEAT = "repeat"
        internal const val ALREADY_QUEUED = "alreadyQueued"
        internal val UNDO_ENQUEUE = SessionCommand("app.plait.listen.UNDO_ENQUEUE", Bundle.EMPTY)
        internal val RESTORE_QUEUE = SessionCommand("app.plait.listen.RESTORE_QUEUE", Bundle.EMPTY)

        /** The last seconds of a timed sleep fade the music out instead of cutting it. */
        private const val FADE_MS = 10_000L

        /** The running service, for [SleepAlarmReceiver] (same process). */
        @Volatile internal var running: PlaybackService? = null
    }

    override fun onCreate() {
        super.onCreate()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(listenUserAgent)
            .setConnectTimeoutMs(10_000)
            .setAllowCrossProtocolRedirects(true)
            .setReadTimeoutMs(20_000)
        val abs = ServerRepository.get(this)
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(AbsMediaFactory(abs, DefaultDataSource.Factory(this, http))))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exo = player
        musicReports = MusicPlaybackReports(abs, player, handler)
        history = PlaybackHistory(this, player, handler, musicReports::played)
        books = BookPlayback(this, player)
        podcasts = PodcastPlayback(this, player)
        spokenCheckpoints = SpokenCheckpointScheduler(
            scheduleTick = { handler.postDelayed(spokenTick, it) },
            cancelTick = { handler.removeCallbacks(spokenTick) },
            scheduleAlarm = { interval ->
                alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + interval,
                    interval, checkpointAlarm())
            },
            cancelAlarm = { alarms.cancel(checkpointAlarm()) },
            save = { saveSpokenCheckpoint() },
        )
        details = DetailsPlayback(this, player)
        absPlayback = AbsPlayback(abs, player, handler)
        sponsors = SponsorPlayback(this, player, handler, sponsorState,
            wakeAlarm = { scheduleWakeAlarm(SystemClock.elapsedRealtime() + it, sponsorAlarm(), idleFallback = true) },
            cancelAlarm = { alarms.cancel(sponsorAlarm()) },
            chapterStop = { currentBoundary()?.wakePosition() },
        )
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

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig,
            ) {
                offloadedOutput = audioTrackConfig.offload
                updateOffloadAndCheckpoints()
            }
        })
        var spokenOwner: QueueOwner? = null
        var playingSpecialQueue = false
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val previousSpoken = spokenOwner
                val wasSpoken = previousSpoken != null
                val wasSpecial = playingSpecialQueue
                val smart = mediaItem?.smartQueue == true
                spokenOwner = mediaItem?.takeIf { it.isSpoken }?.queueOwner
                val playingSpoken = spokenOwner != null
                playingSpecialQueue = playingSpoken || smart
                if (wasSpoken != playingSpoken || wasSpecial != playingSpecialQueue) clearBoundaryTimer()
                if (wasSpoken && !playingSpoken) player.restoreMusicOutput()
                if (mediaItem != null && playingSpoken && spokenOwner != previousSpoken) {
                    if (mediaItem.bookId != null) books.applyItemOptions(mediaItem)
                    else podcasts.applyItemOptions(mediaItem)
                }
                if (mediaItem?.queueBatch != null && spokenOwner != previousSpoken && !restoringQueue &&
                    player.currentPosition == 0L && mediaItem.queuedStart > 0
                ) {
                    player.seekTo(player.currentMediaItemIndex, mediaItem.queuedStart)
                }
                if (smart) {
                    player.shuffleModeEnabled = false
                    player.repeatMode = Player.REPEAT_MODE_OFF
                } else if (wasSpecial && !playingSpecialQueue && !player.isMixedQueue()) {
                    player.shuffleModeEnabled = modes.getBoolean("shuffle", false)
                    player.repeatMode = modes.getInt("repeat", Player.REPEAT_MODE_OFF)
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (player.currentMediaItem?.preserveMusicResume != false) modes.edit().putBoolean("shuffle", shuffleModeEnabled).apply()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                if (player.currentMediaItem?.preserveMusicResume != false) modes.edit().putInt("repeat", repeatMode).apply()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
                when (sleepState.value) {
                    SleepTimer.EndOfChapter -> finishChapterAtMediaEnd()
                    SleepTimer.EndOfSong -> setSleep(0)
                    else -> Unit
                }
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                val boundary = chapterBoundary ?: return
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    // A deliberate chapter jump retargets the timer to the chapter selected by the listener.
                    setChapterStop()
                } else if (new.mediaItemIndex != boundary.itemIndex || new.mediaItem?.mediaId != boundary.itemId) {
                    setSleep(0)
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                updateOffloadAndCheckpoints()
                if (player.playbackState == Player.STATE_ENDED && sleepState.value == SleepTimer.EndOfChapter) {
                    finishChapterAtMediaEnd()
                }
                if (chapterBoundary != null && events.containsAny(
                        Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED,
                    )
                ) {
                    val boundary = chapterBoundary
                    if (boundary != null && boundary.itemId == player.currentMediaItem?.mediaId &&
                        boundary.itemIndex != player.currentMediaItemIndex
                    ) {
                        setChapterStop()
                    } else armChapterStop()
                }
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_TIMELINE_CHANGED,
                    )
                ) {
                    ResumePoint.save(this@PlaybackService, player)
                }
                if (events.contains(Player.EVENT_TIMELINE_CHANGED) ||
                    (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED) && player.isMixedQueue())
                ) ResumePoint.saveQueue(this@PlaybackService, player)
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
                    if (!ownController(controller)) {
                        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                            .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS)
                            .setAvailablePlayerCommands(player.availableCommands.buildUpon()
                                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                                .remove(Player.COMMAND_SET_PLAYLIST_METADATA).build())
                            .build()
                    }
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(
                            MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SLEEP).add(ENQUEUE)
                                .add(UNDO_ENQUEUE).add(RESTORE_QUEUE).add(PLAY_BOOK).add(BOOK_OPTIONS).add(BOOK_FINISHED).add(PLAY_EPISODE)
                                .add(PODCAST_OPTIONS).add(EPISODE_STATE).add(RELEASE_EPISODE_DOWNLOAD).build()
                        )
                        .build()
                }

                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ): ListenableFuture<List<MediaItem>> =
                    if (ownController(controller)) Futures.immediateFuture(mediaItems)
                    else Futures.immediateFailedFuture(SecurityException("Only Listen can supply media items."))

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    if (!ownController(controller)) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    when (customCommand.customAction) {
                        SLEEP.customAction -> setSleep(args.getInt(SLEEP_MINUTES, 0))
                        PLAY_BOOK.customAction -> {
                            val items = readItems(args)
                            val id = items.firstOrNull()?.bookId ?: return badCommand()
                            val index = args.getInt(START_INDEX)
                            val position = args.getLong(START_POSITION)
                            val speed = args.getInt(SPEED_STEP, 10)
                            if (items.any { it.bookId != id } || index !in items.indices || position < 0 || speed !in 5..30) {
                                return badCommand()
                            }
                            clearBoundaryTimer()
                            books.play(items, index, position, speed, args.getBoolean(SKIP_SILENCE))
                        }
                        BOOK_OPTIONS.customAction -> {
                            val id = args.getString(BOOK_ID) ?: return badCommand()
                            val speed = args.getInt(SPEED_STEP, 10)
                            if (speed !in 5..30) return badCommand()
                            books.options(id, speed, args.getBoolean(SKIP_SILENCE))
                        }
                        BOOK_FINISHED.customAction -> {
                            val id = args.getString(BOOK_ID) ?: return badCommand()
                            if (player.currentMediaItem?.bookId == id) clearBoundaryTimer()
                            books.markFinished(id)
                        }
                        PLAY_EPISODE.customAction -> {
                            val item = readItems(args).singleOrNull() ?: return badCommand()
                            val speed = args.getInt(SPEED_STEP, 10)
                            val offset = args.getLong(START_POSITION)
                            if (item.episodeId == null || item.showId == null || speed !in 5..30 || offset < 0) return badCommand()
                            clearBoundaryTimer()
                            podcasts.play(item, offset, speed, args.getBoolean(SKIP_SILENCE))
                        }
                        PODCAST_OPTIONS.customAction -> {
                            val id = args.getLong(SHOW_ID)
                            val speed = args.getInt(SPEED_STEP, 10)
                            if (id == 0L || speed !in 5..30) return badCommand()
                            podcasts.options(id, speed, args.getBoolean(SKIP_SILENCE))
                        }
                        EPISODE_STATE.customAction -> {
                            val id = args.getLong(EPISODE_ID)
                            val state = EpisodeState.entries.getOrNull(args.getInt(STATE, -1)) ?: return badCommand()
                            if (id == 0L || state == EpisodeState.InProgress) return badCommand()
                            if (player.currentMediaItem?.episodeId == id) clearBoundaryTimer()
                            podcasts.mark(id, state)
                        }
                        RELEASE_EPISODE_DOWNLOAD.customAction -> {
                            val id = args.getLong(EPISODE_ID)
                            if (id == 0L) return badCommand()
                            podcasts.releaseDownloadedSource(id)
                        }
                        ENQUEUE.customAction -> {
                            val items = readItems(args)
                            if (items.isEmpty()) return badCommand()
                            val batch = args.getString(QUEUE_BATCH)
                            val owner = items.first().queueOwner
                            if (owner.spoken) {
                                val speed = args.getInt(SPEED_STEP, 10)
                                val offset = args.getLong(START_POSITION)
                                if (batch.isNullOrBlank() || speed !in 5..30 || offset < 0 ||
                                    items.any { it.queueOwner != owner }
                                ) return badCommand()
                                val owners = player.queueItems().map { it.queueOwner }.map(podcasts::canonicalOwner)
                                val target = podcasts.canonicalOwner(owner)
                                val matches = owners.indices.filter { owners[it] == target }
                                if (matches.isNotEmpty()) {
                                    if (!args.getBoolean(MOVE_QUEUED) || player.currentMediaItemIndex in matches) {
                                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putBoolean(ALREADY_QUEUED, true) }))
                                    }
                                    moveQueuedNext(matches, batch)
                                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                                }
                                val queued = items.mapIndexed { index, item ->
                                    item.forQueue(batch, if (index == 0) offset else 0, speed, args.getBoolean(SKIP_SILENCE))
                                }
                                enqueue(queued, next = args.getBoolean(ENQUEUE_NEXT), startIfEmpty = false)
                            } else {
                                if (items.any { it.isSpoken }) return badCommand()
                                val queued = if (player.currentMediaItem?.smartQueue == true) items.map(MediaItem::inSmartQueue) else items
                                enqueue(queued, args.getBoolean(ENQUEUE_NEXT), startIfEmpty = true)
                            }
                        }
                        UNDO_ENQUEUE.customAction -> {
                            val batch = args.getString(QUEUE_BATCH) ?: return badCommand()
                            undoQueueChange(batch)
                        }
                        RESTORE_QUEUE.customAction -> {
                            if (player.mediaItemCount != 0) return badCommand()
                            val items = readItems(args)
                            val index = args.getInt(START_INDEX)
                            val position = args.getLong(START_POSITION)
                            if (index !in items.indices || position < 0) return badCommand()
                            restoringQueue = true
                            try {
                                player.pause()
                                player.setMediaItems(items, index, position)
                                val order = args.getIntArray(QUEUE_SHUFFLE)
                                if (order != null && order.sorted() == items.indices.toList()) {
                                    player.setShuffleOrder(DefaultShuffleOrder(order, SystemClock.elapsedRealtime()))
                                    player.shuffleModeEnabled = true
                                } else {
                                    player.shuffleModeEnabled = false
                                }
                                player.repeatMode = args.getInt(QUEUE_REPEAT).coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
                                player.prepare()
                            } finally {
                                restoringQueue = false
                            }
                        }
                        else -> return super.onCustomCommand(session, controller, customCommand, args)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }

                override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
                    if (ownController(controller)) {
                        ResumePoint.save(this@PlaybackService, player)
                    }
                }
            })
            .build()
    }

    private fun ownController(controller: MediaSession.ControllerInfo): Boolean =
        controller.packageName == packageName && controller.uid == applicationInfo.uid

    @Suppress("DEPRECATION")
    private fun readItems(args: Bundle): List<MediaItem> {
        val bundles = args.getBinder(QUEUE_ITEMS_BINDER)?.let(BundleListRetriever::getList)
            ?: args.getParcelableArrayList<Bundle>(ENQUEUE_ITEMS).orEmpty()
        return bundles.map(MediaItem::fromBundle).takeIf { items -> items.all { it.localConfiguration != null } }.orEmpty()
    }

    private fun badCommand() = Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))

    /**
     * Puts [item] after the current song or at the end of the queue, in both the queue and the shuffle order: a plain
     * add would land at a random place in the shuffle order, so "Play next" would not play next with shuffle on.
     */
    private fun enqueue(items: List<MediaItem>, next: Boolean, startIfEmpty: Boolean) {
        if (exo.currentMediaItem == null) {
            if (!startIfEmpty) {
                exo.pause()
                exo.setMediaItems(items, 0, items.first().queuedStart)
            } else exo.setMediaItems(items)
            exo.prepare()
            if (startIfEmpty) exo.play()
            return
        }
        val order = exo.shuffleOrder()
        val current = exo.currentMediaItemIndex
        val at = if (next) current + 1 else exo.mediaItemCount
        exo.addMediaItems(at, items)
        if (order.size == exo.mediaItemCount - items.size) {
            setQueueShuffle(queueInsertionOrder(order, at, items.size, current.takeIf { next }))
        }
        ResumePoint.saveQueue(this, exo)
    }

    private fun setQueueShuffle(order: List<Int>) {
        exo.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), SystemClock.elapsedRealtime()))
    }

    private fun moveQueuedNext(matches: List<Int>, batch: String) {
        val current = exo.currentMediaItemIndex
        val before = (0 until exo.mediaItemCount).toList()
        val shuffle = exo.shuffleOrder().takeIf { it.size == before.size } ?: before
        val ordered = placeQueueItems(before, matches, current)
        val inverse = ordered.withIndex().associate { (new, old) -> old to new }
        applyQueueOrder(ordered, matches.toSet())
        setQueueShuffle(placeQueueItems(shuffle, matches, current).map(inverse::getValue))
        queueMoveUndo = QueueMoveUndo(batch, exo.queueItems().map(MediaItem::queueRef),
            before.map(inverse::getValue), matches.mapTo(hashSetOf(), inverse::getValue), shuffle)
        ResumePoint.saveQueue(this, exo)
    }

    private fun applyQueueOrder(target: List<Int>, selected: Set<Int>) {
        queueMoves(target, selected).forEach { (from, to) -> exo.moveMediaItem(from, to) }
    }

    private fun undoQueueChange(batch: String) {
        val items = exo.queueItems()
        val move = queueMoveUndo?.takeIf { it.batch == batch }
        if (move != null) {
            queueMoveUndo = null
            if (items.map(MediaItem::queueRef) != move.afterMove) return
            applyQueueOrder(move.originalOrder, move.movedIndices)
            setQueueShuffle(move.originalShuffle)
        } else {
            queueUndoIndices(items.map { it.queueBatch }, batch).forEach(exo::removeMediaItem)
        }
        ResumePoint.saveQueue(this, exo)
    }

    private val alarms get() = getSystemService(AlarmManager::class.java)

    private fun playbackAlarm(action: String) = PendingIntent.getBroadcast(
        this, 0, Intent(this, SleepAlarmReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun sleepAlarm() = playbackAlarm(SleepAlarmReceiver.SLEEP)
    private fun sponsorAlarm() = playbackAlarm(SleepAlarmReceiver.SPONSOR)
    internal fun onSponsorAlarm() = sponsors.onAlarm()
    internal fun unskipSponsor(token: Long) = sponsors.unskip(token)

    private fun chapterAlarm() = playbackAlarm(SleepAlarmReceiver.CHAPTER)
    private fun checkpointAlarm() = playbackAlarm(SleepAlarmReceiver.CHECKPOINT)

    /** Wake the app for a timer even when the hardware audio sink is playing with the CPU asleep. */
    private fun scheduleWakeAlarm(at: Long, operation: PendingIntent, idleFallback: Boolean = false) {
        if (alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
                return
            } catch (_: SecurityException) {
                // The grant may have been revoked after the capability check.
            }
        }
        if (idleFallback) alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
        else alarms.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, 15_000, operation)
    }

    private fun updateOffloadAndCheckpoints() {
        if (running !== this) return
        val playing = exo.isPlaying
        offloadState.value = offloadedOutput && playing
        sponsors.offload(offloadedOutput)
        absPlayback.offload(offloadedOutput)
        musicReports.offload(offloadedOutput)
        spokenCheckpoints.update(playing && (exo.currentMediaItem?.isSpoken == true ||
            offloadedOutput && MusicKey.from(exo.currentMediaItem?.mediaId) != null), offloadedOutput)
    }

    private fun saveSpokenCheckpoint(complete: () -> Unit = {}) {
        ResumePoint.save(this, exo)
        if (offloadedOutput) {
            absPlayback.checkpoint()
            history.checkpoint()
            musicReports.checkpoint()
        }
        val item = exo.currentMediaItem
        when {
            item?.bookId != null -> books.save(complete)
            item?.episodeId != null -> podcasts.save(complete)
            else -> complete()
        }
    }

    internal fun onCheckpointAlarm(complete: () -> Unit) {
        if (spokenCheckpoints.mode == SpokenCheckpointMode.Alarm && exo.isPlaying && offloadedOutput) {
            saveSpokenCheckpoint(complete)
        } else complete()
    }

    private fun releaseFadeLock() {
        fadeLock?.takeIf { it.isHeld }?.release()
        fadeLock = null
    }

    /** The alarm went off: hold the CPU awake through the fade and run the timer now. */
    internal fun onSleepAlarm() {
        if (sleepState.value !is SleepTimer.At) return
        if (fadeLock == null) {
            fadeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlaitMusic:sleepFade")
                .apply {
                    setReferenceCounted(false)
                    acquire(FADE_MS + 15_000)
                }
        }
        handler.removeCallbacks(sleepTick)
        sleepStep()
    }

    private fun setSleep(minutes: Int) {
        handler.removeCallbacks(sleepTick)
        getSystemService(AlarmManager::class.java).cancel(sleepAlarm())
        releaseFadeLock()
        exo.volume = 1f
        cancelChapterCallbacks()
        chapterBoundary = null
        exo.pauseAtEndOfMediaItems = false
        when {
            minutes == SLEEP_END_OF_SONG && exo.currentMediaItem?.isSpoken != true -> {
                exo.pauseAtEndOfMediaItems = true
                sleepState.value = SleepTimer.EndOfSong
            }
            minutes == SLEEP_END_OF_CHAPTER -> setChapterStop()
            minutes > 0 -> {
                sleepAt = SystemClock.elapsedRealtime() + minutes * 60_000L
                sleepState.value = SleepTimer.At(sleepAt)
                scheduleWakeAlarm(sleepAt - FADE_MS, sleepAlarm())
                sleepStep()
            }
            else -> sleepState.value = SleepTimer.Off
        }
        sponsors.arm()
    }

    private fun setChapterStop() {
        val item = exo.currentMediaItem
        val chapters = if (item?.bookId != null) item.chapterStarts.map { Chapter(0, it, "") }
        else {
            val remote = AbsKey.source(item?.localConfiguration?.uri?.toString())?.first?.let { ServerRepository.get(this).item(it) }
            val episodeChapters = remote?.chapters?.map { Chapter(it.part, it.start, it.title, it.end) }
                ?: item?.episodeId?.let { PodcastRepository.get(this).catalog.value?.episode(it)?.chapters }.orEmpty()
            normalizeEpisodeChapters(episodeChapters, exo.duration, ordered = true)
        }
        val window = chapterWindow(chapters, exo.currentPosition)
        if (item == null || window == null || exo.playbackState == Player.STATE_ENDED) {
            setSleep(0)
            return
        }
        chapterBoundary = ChapterBoundary(exo.currentMediaItemIndex, item.mediaId, window.end)
        sleepState.value = SleepTimer.EndOfChapter
        armChapterStop()
    }

    private fun cancelChapterCallbacks() {
        chapterArm++
        chapterStop?.cancel()
        chapterStop = null
        chapterPause?.let(handler::removeCallbacks)
        chapterPause = null
        chapterWakeLock?.takeIf { it.isHeld }?.release()
        chapterWakeLock = null
        alarms.cancel(chapterAlarm())
    }

    private fun currentBoundary(): ChapterBoundary? = chapterBoundary?.takeIf {
        it.itemIndex == exo.currentMediaItemIndex && it.itemId == exo.currentMediaItem?.mediaId
    }

    private fun ChapterBoundary.mediaEnd(): Boolean = end == null || exo.duration > 0 && end >= exo.duration

    private fun ChapterBoundary.wakePosition(): Long? =
        if (mediaEnd()) exo.duration.takeIf { it > 0 } else end

    private fun armChapterStop() {
        cancelChapterCallbacks()
        val boundary = currentBoundary() ?: return
        exo.pauseAtEndOfMediaItems = boundary.mediaEnd()
        if (!exo.isPlaying) return
        val end = boundary.wakePosition() ?: return
        val position = exo.currentPosition
        val speed = exo.playbackParameters.speed
        if (position >= end) {
            stopAtChapterBoundary(boundary, end)
            return
        }
        armChapterAlarm(chapterAlarmDelay(end, position, speed))
        if (!boundary.mediaEnd()) {
            val arm = chapterArm
            val message = exo.createMessage { _, _ ->
                if (chapterArm == arm) stopAtChapterBoundary(boundary, end)
            }.setLooper(handler.looper).setPosition(boundary.itemIndex, chapterStopPosition(end, position, speed))
            chapterStop = message
            message.send()
        }
    }

    private fun armChapterAlarm(delay: Long) {
        scheduleWakeAlarm(SystemClock.elapsedRealtime() + delay, chapterAlarm(), idleFallback = true)
    }

    internal fun onChapterAlarm() {
        val boundary = currentBoundary() ?: return
        val end = boundary.wakePosition() ?: return
        when (val action = chapterAlarmAction(exo.isPlaying, end, exo.currentPosition, exo.playbackParameters.speed)) {
            ChapterAlarmAction.Ignore -> Unit
            is ChapterAlarmAction.PauseAfter -> {
                if (chapterPause != null) return
                chapterWakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlaitListen:chapterPause")
                    .apply {
                        setReferenceCounted(false)
                        acquire(CHAPTER_WAKE_TIMEOUT_MS)
                    }
                chapterPause = Runnable { stopAtChapterBoundary(boundary, end) }
                    .also { handler.postDelayed(it, action.delay) }
            }
            is ChapterAlarmAction.Rearm -> armChapterAlarm(action.delay)
        }
    }

    private fun stopAtChapterBoundary(boundary: ChapterBoundary, end: Long) {
        if (currentBoundary() !== boundary || !exo.isPlaying) return
        finishChapterPause(boundary, end)
    }

    private fun finishChapterAtMediaEnd() {
        val boundary = currentBoundary()
        val end = boundary?.wakePosition()
        if (boundary != null && end != null) finishChapterPause(boundary, end) else setSleep(0)
    }

    private fun finishChapterPause(boundary: ChapterBoundary, end: Long) {
        // Clear the target before callbacks from the pause or corrective seek can retarget it.
        chapterBoundary = null
        try {
            exo.pause()
            chapterPositionAfterPause(exo.currentPosition, end)?.let { exo.seekTo(boundary.itemIndex, it) }
        } finally {
            setSleep(0)
        }
    }

    private fun clearBoundaryTimer() {
        if (sleepState.value == SleepTimer.EndOfSong || sleepState.value == SleepTimer.EndOfChapter) setSleep(0)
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
        books.save()
        podcasts.save()
        absPlayback.checkpoint()
        musicReports.checkpoint()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(sleepTick)
        cancelChapterCallbacks()
        chapterBoundary = null
        spokenCheckpoints.update(playingSpoken = false, offload = false)
        alarms.cancel(sleepAlarm())
        releaseFadeLock()
        if (running === this) running = null
        sleepState.value = SleepTimer.Off
        ResumePoint.save(this, session.player)
        history.close()
        books.close()
        podcasts.close()
        musicReports.close()
        absPlayback.close()
        sponsors.close()
        details.close()
        session.player.release()
        session.release()
        offloadState.value = false
        super.onDestroy()
    }
}

/** Explicit alarm broadcasts are useful only while the matching playback service is alive. */
@UnstableApi
class SleepAlarmReceiver : BroadcastReceiver() {
    companion object {
        const val SLEEP = "app.plait.listen.sleepAlarm"
        const val CHAPTER = "app.plait.listen.chapterAlarm"
        const val SPONSOR = "app.plait.listen.sponsorAlarm"
        const val CHECKPOINT = "app.plait.listen.spokenCheckpoint"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val playback = PlaybackService.running ?: return
        when (intent.action) {
            CHECKPOINT -> {
                val result = goAsync()
                playback.onCheckpointAlarm(result::finish)
            }
            CHAPTER -> playback.onChapterAlarm()
            SPONSOR -> playback.onSponsorAlarm()
            SLEEP -> playback.onSleepAlarm()
        }
    }
}

internal sealed interface SleepTimer {
    data object Off : SleepTimer
    data object EndOfSong : SleepTimer
    data object EndOfChapter : SleepTimer
    /** Ends at this SystemClock.elapsedRealtime(). */
    data class At(val endsAt: Long) : SleepTimer
}
