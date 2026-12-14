package app.plait.listen

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal data class DetailsProgress(
    val checked: Int = 0,
    val total: Int = 0,
    val filled: Int = 0,
    val running: Boolean = false,
    val complete: Boolean = false,
)

internal object AppleFill {
    private const val IMMEDIATE = 60
    private const val DAILY = 61
    private val mutable = MutableStateFlow(DetailsProgress())
    val progress = mutable.asStateFlow()
    private fun preferences(context: Context) = context.getSharedPreferences("appleFillProgress", Context.MODE_PRIVATE)

    fun read(context: Context) {
        with(preferences(context)) {
            mutable.value = mutable.value.copy(
                checked = getInt("checked", 0), total = getInt("total", 0), filled = getInt("filled", 0),
                complete = getBoolean("complete", false),
            )
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        AppleSettings.setAutomatic(context, enabled)
        if (!enabled) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            jobs.cancel(IMMEDIATE)
            jobs.cancel(DAILY)
            mutable.value = mutable.value.copy(running = false)
        } else {
            reset(context)
            schedule(context, immediate = true)
        }
    }

    fun schedule(context: Context, immediate: Boolean = false) {
        if (!AppleSettings.automatic(context)) return
        val jobs = context.getSystemService(JobScheduler::class.java)
        fun builder(id: Int) = JobInfo.Builder(id, ComponentName(context, AppleDetailsJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true)
        if (jobs.getPendingJob(DAILY) == null) jobs.schedule(builder(DAILY).setPeriodic(DAY_MILLIS).build())
        if (immediate && jobs.getPendingJob(IMMEDIATE) == null) jobs.schedule(builder(IMMEDIATE).build())
    }

    internal fun reset(context: Context) {
        preferences(context).edit().clear().apply()
        mutable.value = DetailsProgress()
    }

    internal fun cursor(context: Context) = preferences(context).getString("cursor", null)

    internal fun update(context: Context, value: DetailsProgress, cursor: String? = null) {
        mutable.value = value
        preferences(context).edit().apply {
            putInt("checked", value.checked)
            putInt("total", value.total)
            putInt("filled", value.filled)
            putBoolean("complete", value.complete)
            if (cursor != null) putString("cursor", cursor)
        }.apply()
    }
}

class AppleDetailsJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val network = params.network ?: return false
        if (!AppleSettings.automatic(this) || !hasAudioAccess() || !isUnmetered(this, network) || !lock.tryLock()) return false
        jobs[params.jobId] = scope.launch {
            val retry = try {
                fill(network)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AppleDetails", "Automatic fill paused")
                true
            } finally {
                AppleFill.update(this@AppleDetailsJob, AppleFill.progress.value.copy(running = false))
                lock.unlock()
            }
            jobs.remove(params.jobId)
            jobFinished(params, retry)
        }
        return true
    }

    private suspend fun fill(network: android.net.Network) {
        val context = this
        AppleFill.read(context)
        if (AppleFill.progress.value.complete) AppleFill.reset(context)
        val cursor = AppleFill.cursor(context)
        val checked = AppleFill.progress.value.checked
        val filled = AppleFill.progress.value.filled
        val folders = BookFolders.read(context)
        val catalog = if (folders.isEmpty()) null else readBooks(context, true, folders)
        val hidden = HiddenTracks.read(context)
        val raw = readMusic(context).tracks.filterNot { catalog?.contains(it) == true }.sortedBy { it.id }
        val files = raw.map { it.fingerprint } + catalog?.books.orEmpty().map { it.detailsSource.file }
        val store = DetailsStore(ListenDatabase.get(context))
        val matches = withContext(Dispatchers.IO) { FingerprintMatches(store.rows(), files) }
        val remaining = raw.filter { it.id !in hidden && (cursor == null || it.id > cursor) }
        var state = DetailsProgress(checked, checked + remaining.size, filled, running = true)
        AppleFill.update(context, state)
        val apple = AppleClient(context, network)
        for (track in remaining) {
            coroutineContext.ensureActive()
            if (!AppleSettings.automatic(context)) return
            if (!isUnmetered(context, network)) throw java.io.IOException("Unmetered network unavailable")
            val tags = track.fileMetadata
            val existing = tags.merged(matches.find(track.fingerprint)?.values)
            val artist = existing.artist
            val title = existing.title
            var changed = 0
            if (!artist.isNullOrBlank() && !title.isNullOrBlank() && track.duration > 0) {
                val missingTags = DetailField.entries.any { it != DetailField.Artwork && existing.value(it) == null }
                val missingArt = existing.art == null && ArtworkCache.load(context, track.uri, 64, embeddedAudio = true) == null
                if (missingTags || missingArt) {
                    val candidates = apple.search(AppleEntity.Song, "$artist $title")
                    val match = automaticMatch(existing, track.duration, candidates)
                    if (match != null) {
                        val candidate = if (existing.albumArtist == null || existing.tracks == null) apple.withAlbumDetails(match) else match
                        val art = if (missingArt) PodcastArtwork.apple(context, candidate.image, network)?.absolutePath else null
                        val patch = candidate.metadata.copy(art = art)
                        coroutineContext.ensureActive()
                        if (!AppleSettings.automatic(context)) return
                        changed = withContext(Dispatchers.IO) {
                            store.apply(listOf(track.detailsSource), files, patch, onlyMissing = true)
                        }
                    }
                }
            }
            state = state.copy(checked = state.checked + 1, filled = state.filled + changed)
            AppleFill.update(context, state, track.id)
        }
        AppleFill.update(context, state.copy(running = false, complete = true))
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return AppleSettings.automatic(this)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        val lock = Mutex()
    }
}
