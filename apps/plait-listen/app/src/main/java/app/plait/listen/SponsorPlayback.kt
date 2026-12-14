package app.plait.listen

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.PowerManager
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal data class SponsorNotice(val token: Long, val segment: SponsorSegment)
internal data class SponsorDisplay(
    val mediaId: String? = null,
    val skipped: List<SponsorSegment> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val notice: SponsorNotice? = null,
    val durationMismatch: Pair<Long, String>? = null,
)

@UnstableApi
internal class SponsorPlayback(
    private val context: Context,
    private val player: ExoPlayer,
    private val handler: Handler,
    private val display: MutableStateFlow<SponsorDisplay>,
    private val wakeAlarm: (Long) -> Unit,
    private val cancelAlarm: () -> Unit,
    private val chapterStop: () -> Long?,
) : Player.Listener {
    private val preferences = SponsorSettings.preferences(context)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val repository = PodcastRepository.get(context)
    private var load: Job? = null
    private var item: MediaItem? = null
    private var source: Uri? = null
    private var duration = 0L
    private var feedChapters = emptyList<Chapter>()
    private var segments = emptyList<SponsorSegment>()
    private var session = SponsorSkipSession()
    private var message: PlayerMessage? = null
    private var pending: Runnable? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var scheduled: SponsorSegment? = null
    private var generation = 0L
    private var noticeToken = 0L
    private var offloaded = false
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "offline" || key == "online" || SponsorCategory.entries.any { it.api == key }) reload()
    }

    init {
        display.value = SponsorDisplay()
        player.addListener(this)
        preferences.registerOnSharedPreferenceChangeListener(listener)
        scope.launch {
            repository.catalog.collect { catalog ->
                if (source?.scheme in setOf("content", "file")) return@collect
                val chapters = item?.episodeId?.let { catalog?.episode(it)?.chapters }.orEmpty()
                if (feedChapters != chapters) {
                    feedChapters = chapters
                    reload()
                }
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        item = mediaItem
        source = mediaItem?.localConfiguration?.uri
        duration = 0L
        session = SponsorSkipSession()
        feedChapters = mediaItem?.episodeId?.let { repository.catalog.value?.episode(it)?.chapters }.orEmpty()
        display.value = display.value.copy(mediaId = mediaItem?.mediaId, skipped = emptyList(), chapters = emptyList(), notice = null)
        reload()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val uri = player.currentMediaItem?.localConfiguration?.uri
        val length = player.duration.coerceAtLeast(0)
        if (source != uri || length != duration) {
            source = uri
            duration = length
            reload()
        }
        if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_TIMELINE_CHANGED)) arm()
    }

    fun offload(active: Boolean) {
        if (offloaded == active) return
        offloaded = active
        arm()
    }

    private fun reload() {
        load?.cancel()
        segments = emptyList()
        disarm()
        val settings = SponsorSettings.read(context)
        if (!settings.enabled || duration <= 0 || item?.bookId != null || item == null) return
        val uri = source ?: return
        val length = duration
        val local = uri.scheme in setOf("content", "file")
        val episodeId = item?.episodeId
        load = scope.launch {
            val marked = if (settings.offline) {
                val chapters = if (local) localEpisodeChapters(context, uri.toString(), length) else feedChapters
                if (item?.episodeId == null) display.value = display.value.copy(chapters = chapters)
                markedSponsors(chapters, length, settings.categories)
            } else emptyList()
            segments = mergeSponsors(marked)
            arm()
            if (!settings.online || !local) return@launch
            val lookup = try {
                val video = localYoutubeSource(context, uri) ?: return@launch
                lookupSponsors(context, video, length)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            if (episodeId != null) {
                preferences.edit().putString("mismatch:$episodeId", uri.toString().takeIf { lookup.differentDuration }).apply()
                display.value = display.value.copy(durationMismatch = if (lookup.differentDuration) episodeId to uri.toString() else null)
            }
            segments = mergeSponsors(marked + lookup.segments.filter { it.category in settings.categories })
            arm()
        }
    }

    private fun disarm() {
        generation++
        message?.cancel()
        message = null
        pending?.let(handler::removeCallbacks)
        pending = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        if (scheduled != null) cancelAlarm()
        scheduled = null
    }

    fun arm() {
        disarm()
        if (!player.isPlaying || player.currentMediaItemIndex < 0) return
        val segment = session.next(segments, player.currentPosition) ?: return
        // Let an active sleep timer stop playback before a skip that would cross its boundary.
        if (chapterStop()?.let { it <= segment.end } == true) return
        scheduled = segment
        val version = generation
        val position = player.currentPosition
        if (position >= segment.start) {
            pending = Runnable { skip(version, segment) }.also(handler::post)
        } else {
            message = player.createMessage { _, _ -> skip(version, segment) }.setLooper(handler.looper)
                .setPosition(player.currentMediaItemIndex, segment.start).also { it.send() }
            if (offloaded) wakeAlarm(chapterAlarmDelay(segment.start, position, player.playbackParameters.speed))
        }
    }

    fun onAlarm() {
        val segment = scheduled ?: return
        if (!offloaded || !player.isPlaying) return
        when (val action = chapterAlarmAction(true, segment.start, player.currentPosition, player.playbackParameters.speed)) {
            ChapterAlarmAction.Ignore -> Unit
            is ChapterAlarmAction.Rearm -> wakeAlarm(action.delay)
            is ChapterAlarmAction.PauseAfter -> {
                if (pending != null) return
                val version = generation
                wakeLock = context.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlaitListen:sponsorSkip")
                    .apply { setReferenceCounted(false); acquire(CHAPTER_WAKE_TIMEOUT_MS) }
                pending = Runnable { skip(version, segment) }.also { handler.postDelayed(it, action.delay) }
            }
        }
    }

    private fun skip(version: Long, segment: SponsorSegment) {
        if (version != generation || !player.isPlaying || player.currentMediaItem?.mediaId != item?.mediaId) return
        if (chapterStop()?.let { it <= segment.end } == true) {
            disarm()
            return
        }
        val position = player.currentPosition
        if (position >= segment.end || position < segment.start - 50) {
            arm()
            return
        }
        val lock = wakeLock
        wakeLock = null
        disarm()
        try {
            val notice = SponsorNotice(++noticeToken, segment)
            display.value = display.value.let { it.copy(skipped = (it.skipped + segment).distinct(), notice = notice) }
            player.seekTo(segment.end)
        } finally {
            lock?.takeIf { it.isHeld }?.release()
        }
    }

    fun unskip(token: Long) {
        val notice = display.value.notice?.takeIf { it.token == token } ?: return
        session.unskip(notice.segment)
        display.value = display.value.let { it.copy(skipped = it.skipped - notice.segment, notice = null) }
        player.seekTo(notice.segment.start)
        arm()
    }

    fun close() {
        disarm()
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
        player.removeListener(this)
        scope.cancel()
        display.value = SponsorDisplay()
    }
}
