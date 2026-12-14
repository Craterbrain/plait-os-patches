package app.plait.listen

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal class PodcastRepository private constructor(private val context: Context) {
    private val data = PodcastData(ListenDatabase.get(context))
    private val downloads = context.getSystemService(DownloadManager::class.java)
    private val localMutex = Mutex()
    private val refreshMutex = Mutex()
    private val subscriptions = Mutex()
    private var feeds: PodcastCatalog? = null
    private var chapterCache: Map<Long, EpisodeChapterCache>? = null
    private val chapterLoads = Array(8) { Mutex() }
    private var external = emptyList<LocalEpisode>()
    private var progress: Map<Long, LocalEpisodeProgress>? = null
    private var links = emptyMap<Long, Long>()
    private val settingsPrefs = context.getSharedPreferences("localPodcastOptions", Context.MODE_PRIVATE)
    private val mutableCatalog = MutableStateFlow<PodcastCatalog?>(null)
    val catalog = mutableCatalog.asStateFlow()
    private val mutableRefreshing = MutableStateFlow(false)
    val refreshing = mutableRefreshing.asStateFlow()
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        val completed = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                if (id <= 0L) return
                val pending = goAsync()
                runInBackground {
                    try {
                        reconcileDownloads(id)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        ContextCompat.registerReceiver(context, completed, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun runInBackground(action: suspend PodcastRepository.() -> Unit) {
        work.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Podcasts", "Could not update podcasts")
            }
        }
    }

    suspend fun open(): Int {
        local {
            reconcileDownloadsLocked()
            scheduleLocked()
        }
        return refresh()
    }

    suspend fun subscribe(candidate: String, artwork: String? = null, localTitle: String? = null): Boolean = subscriptions.withLock {
        val url = httpUrl(candidate) ?: throw IOException("Enter an HTTP or HTTPS feed URL")
        val alias = localTitle?.let(::podcastName)?.takeIf(String::isNotBlank)
        fun link(id: Long) {
            if (alias != null) settingsPrefs.edit().putLong("link:$alias", id).apply()
        }
        val existing = local {
            val current = snapshot()
            current.shows.firstOrNull { it.feedUrl == url || it.validators?.url == url }?.also {
                link(it.id)
                if (alias != null) publish(current)
            }
        }
        if (existing != null) return false
        val response = PodcastNetwork.fetch(url)
        val feed = parse(response) ?: throw IOException("The server returned an empty feed")
        local {
            val current = snapshot()
            val duplicate = current.shows.firstOrNull { it.feedUrl == url || it.validators?.url == response.validators.url }
            if (duplicate != null) {
                link(duplicate.id)
                if (alias != null) publish(current)
                return@local false
            }
            val id = data.upsertFeed(url, null, feed.copy(image = feed.image ?: artwork), response.validators) ?: return@local false
            link(id)
            val localShowId = podcastId("show", alias ?: podcastName(feed.title))
            if (settingsPrefs.contains("$localShowId.speed")) {
                data.setOptions(id, ShowSettings(speedStep = settingsPrefs.getInt("$localShowId.speed", 10),
                    skipSilence = settingsPrefs.getBoolean("$localShowId.silence", false)))
            }
            reload()
            scheduleLocked()
            autoDownloadLocked(id)
            true
        }
    }

    /** Returns the number of feeds that could not refresh. Cached entries stay available. */
    suspend fun refresh(network: Network? = null): Int {
        if (!refreshMutex.tryLock()) return 0
        mutableRefreshing.value = true
        try {
            val shows = local {
                reconcileDownloadsLocked()
                snapshot().shows
            }
            var failures = 0
            for (show in shows) {
                coroutineContext.ensureActive()
                if (network != null && !isUnmetered(context, network)) return failures + 1
                if (local { snapshot().show(show.id) == null }) continue
                try {
                    val response = PodcastNetwork.fetch(show.feedUrl, show.validators, network)
                    val feed = parse(response)
                    local {
                        if (data.upsertFeed(show.feedUrl, show.id, feed, response.validators) != null) {
                            if (feed != null || show.validators != response.validators) reload()
                            autoDownloadLocked(show.id)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failures++
                }
            }
            return failures
        } finally {
            mutableRefreshing.value = false
            refreshMutex.unlock()
        }
    }

    suspend fun refreshInterval(hours: Int) = local {
        PodcastSchedule.setHours(context, hours)
        scheduleLocked(force = true)
    }

    suspend fun loadChapters(id: Long) = chapterLoads[id.hashCode() and (chapterLoads.size - 1)].withLock {
        val episode = local {
            snapshot()
            mutableCatalog.value?.episode(id)?.takeIf { it.mayHaveChapters }
        } ?: return@withLock
        val key = episode.chapterKey
        if (local { cachedChapters()[episode.id]?.let { it.source == key && it.retryAfter > System.currentTimeMillis() } == true }) {
            return@withLock
        }
        var retryAfter = Long.MAX_VALUE
        val chapters = firstEpisodeChapters(
            {
                val url = episode.chaptersUrl
                if (url == null) emptyList() else try {
                    val response = PodcastNetwork.fetch(url, maxBytes = MAX_CHAPTER_BYTES)
                    response.bytes?.let { parsePodcastChapters(it, response.validators.url, episode.duration) }.orEmpty()
                } catch (_: IOException) {
                    retryAfter = System.currentTimeMillis() + 5 * 60_000L
                    emptyList()
                }
            },
            { localEpisodeChapters(context, episode.localUri, episode.duration) },
        )
        local {
            val latest = mutableCatalog.value?.episode(episode.id)
            if (latest?.chapterKey != key) return@local
            val entry = EpisodeChapterCache(key, chapters, retryAfter)
            data.setChapterCache(episode.id, entry)
            chapterCache = cachedChapters() + (episode.id to entry)
            publish(snapshot())
        }
    }

    private fun cachedChapters() = chapterCache ?: data.chapterCache().also { chapterCache = it }

    suspend fun replaceExternal(episodes: List<LocalEpisode>) {
        withContext(Dispatchers.IO) { YtdlnisSettings.linkNewFiles(context, episodes) }
        local {
            external = episodes
            publish(snapshot())
        }
    }

    suspend fun settings(id: Long, options: ShowSettings) = local {
        if (id < 0) {
            settingsPrefs.edit().putInt("$id.speed", options.speedStep).putBoolean("$id.silence", options.skipSilence).apply()
            publish(snapshot())
            return@local
        }
        if (data.setOptions(id, options) == 0) return@local
        val current = reload()
        if (options.deletePlayed) current.episodes.filter { it.showId == id && it.state == EpisodeState.Played }
            .forEach { removeDownloadLocked(it.id) }
        autoDownloadLocked(id)
    }

    suspend fun removeShow(id: Long) = local {
        val downloadIds = snapshot().episodes.filter { it.showId == id }.mapNotNull { it.downloadId }.toLongArray()
        if (downloadIds.isNotEmpty()) downloads.remove(*downloadIds)
        if (data.removeShow(id) != 0) reload()
        scheduleLocked()
    }

    suspend fun setProgress(id: Long, position: Long, state: EpisodeState) = local {
        val offset = if (state == EpisodeState.Played) 0L else position.coerceAtLeast(0)
        val value = LocalEpisodeProgress(offset, state)
        val target = links[id] ?: id
        if (target < 0) {
            if (localProgress()[target] != value) {
                storeProgress(target, value)
                publish(snapshot())
            }
            return@local
        }
        val episode = snapshot().episode(target) ?: return@local
        if (offset != episode.position || state != episode.state) {
            links.filterValues { it == target }.keys.forEach { storeProgress(it, value) }
            if (data.setProgress(target, offset, state) != 0) updateEpisode(episode.copy(position = offset, state = state))
        }
        if (state == EpisodeState.Played && snapshot().show(episode.showId)?.settings?.deletePlayed == true) {
            removeDownloadLocked(target)
        }
    }

    suspend fun download(id: Long) = local {
        val episode = snapshot().episode(id) ?: return@local
        enqueueLocked(episode, unmeteredOnly = false)
    }

    suspend fun removeDownload(id: Long) = local { removeDownloadLocked(id, manually = true) }

    private suspend fun parse(response: PodcastResponse): PodcastFeed? = withContext(Dispatchers.IO) {
        response.bytes?.let { readPodcastFeed(podcastXml(it), response.validators.url) }
    }

    private suspend fun reconcileDownloads(id: Long) = local { reconcileDownloadsLocked(id) }

    private fun reconcileDownloadsLocked(id: Long? = null) {
        val items = downloadReconciliationItems(snapshot().episodes, id)
        if (items.isEmpty()) return
        val downloadIds = items.mapNotNull { it.downloadId }.toLongArray()
        val statuses = downloads.query(DownloadManager.Query().setFilterById(*downloadIds))?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val statusIndex = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            buildMap<Long, Int> {
                while (cursor.moveToNext()) put(cursor.getLong(idIndex), cursor.getInt(statusIndex))
            }
        } ?: return
        val updates = mutableMapOf<Long, PodcastEpisode>()
        for (episode in items) {
            val downloadId = episode.downloadId ?: continue
            val status = statuses[downloadId]
            if (status == DownloadManager.STATUS_SUCCESSFUL && episode.localUri == null) {
                val uri = downloads.getUriForDownloadedFile(downloadId)?.toString()
                if (uri != null) {
                    data.setDownload(episode.id, downloadId, uri)
                    updates[episode.id] = episode.copy(localUri = uri)
                }
            } else if (status == null || status == DownloadManager.STATUS_FAILED) {
                if (status != null) downloads.remove(downloadId)
                data.setDownload(episode.id, null, null)
                updates[episode.id] = episode.copy(downloadId = null, localUri = null)
            }
        }
        if (updates.isNotEmpty()) {
            val current = snapshot()
            publish(current.copy(episodes = current.episodes.map { updates[it.id] ?: it }))
            updates.values.filter { it.localUri != null }.forEach { episode ->
                runInBackground { loadChapters(episode.id) }
            }
        }
    }

    private fun autoDownloadLocked(showId: Long) {
        val current = snapshot()
        val count = current.show(showId)?.settings?.newest ?: return
        if (count == 0 || !isUnmetered(context)) return
        current.episodes.asSequence().filter { it.showId == showId }.take(count)
            .filter { it.state != EpisodeState.Played && it.downloadId == null && !it.autoDownloadBlocked }
            .forEach { episode ->
                try {
                    enqueueLocked(episode, unmeteredOnly = true)
                } catch (e: RuntimeException) {
                    Log.w("Podcasts", "Could not queue automatic download")
                }
            }
    }

    private fun enqueueLocked(episode: PodcastEpisode, unmeteredOnly: Boolean) {
        if (episode.downloadId != null || episode.id in links.values) return
        val filename = "${episode.id}-${UUID.randomUUID()}.audio"
        val request = DownloadManager.Request(Uri.parse(episode.audioUrl))
            .setTitle(episode.title)
            .addRequestHeader("User-Agent", listenUserAgent)
            .setAllowedOverMetered(!unmeteredOnly)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_PODCASTS, filename)
        val id = downloads.enqueue(request)
        try {
            check(id >= 0 && data.setDownload(episode.id, id, null, blockAuto = false) != 0) { "Download could not be saved" }
            updateEpisode(episode.copy(downloadId = id, localUri = null, autoDownloadBlocked = false))
        } catch (e: RuntimeException) {
            if (id >= 0) downloads.remove(id)
            throw e
        }
    }

    private fun removeDownloadLocked(id: Long, manually: Boolean = false) {
        val episode = snapshot().episode(id) ?: return
        val download = episode.downloadId
        if (download == null && !manually) return
        if (download != null) downloads.remove(download)
        val blocked = manually || episode.autoDownloadBlocked
        data.setDownload(id, null, null, blockAuto = blocked)
        updateEpisode(episode.copy(downloadId = null, localUri = null, autoDownloadBlocked = blocked))
    }

    private fun scheduleLocked(force: Boolean = false) {
        PodcastSchedule.update(context, subscribed = snapshot().shows.isNotEmpty(), force = force)
    }

    private fun updateEpisode(episode: PodcastEpisode) {
        val current = snapshot()
        publish(current.copy(episodes = current.episodes.map { if (it.id == episode.id) episode else it }))
    }

    private fun localProgress() = progress ?: data.localProgress().also { progress = it }

    private fun storeProgress(id: Long, value: LocalEpisodeProgress) {
        data.setLocalProgress(id, value)
        progress = localProgress() + (id to value)
    }

    private fun publish(base: PodcastCatalog): PodcastCatalog {
        val aliases = external.map { podcastName(it.show) }.distinct().mapNotNull { name ->
            settingsPrefs.getLong("link:$name", 0).takeIf { it != 0L }?.let { name to it }
        }.toMap()
        fun merge(current: PodcastCatalog) = mergeLocalPodcasts(current, external, localProgress(), aliases, YtdlnisSettings.links(context, external)) { id ->
            ShowSettings(speedStep = settingsPrefs.getInt("$id.speed", 10), skipSilence = settingsPrefs.getBoolean("$id.silence", false))
        }
        var current = base
        var merged = merge(base)
        val previous = localProgress()
        val carried = merged.links.entries.filter { links[it.key] != it.value }.groupBy { it.value }
        if (carried.isNotEmpty()) {
            current = base.copy(episodes = base.episodes.map { episode ->
                val saved = carried[episode.id].orEmpty().mapNotNull { previous[it.key] }
                    .firstOrNull { it.state != EpisodeState.New || it.position > 0 }
                if (saved == null || episode.state != EpisodeState.New || episode.position != 0L) episode
                else {
                    data.setProgress(episode.id, saved.position, saved.state)
                    episode.copy(state = saved.state, position = saved.position)
                }
            })
            merged = merge(current)
        }
        feeds = current
        val waiting = YtdlnisSettings.waiting(context).associateBy(WaitingVideo::episode)
        for (file in external) {
            val episode = merged.links[file.id] ?: continue
            val entry = waiting[episode] ?: continue
            if (file.added?.let { it >= entry.sent - 2_000 } == true) {
                YtdlnisSettings.prefs(context).edit().remove("waiting:$episode").apply()
            }
        }
        links = merged.links
        val cache = cachedChapters()
        mutableCatalog.value = merged.catalog.copy(episodes = merged.catalog.episodes.map { episode ->
            val entry = cache[episode.id]?.takeIf { it.source == episode.chapterKey }
            if (entry == null) episode else episode.copy(chapters = entry.chapters, chaptersLoaded = true)
        })
        return current
    }

    private fun reload(): PodcastCatalog = publish(data.read())
    private fun snapshot(): PodcastCatalog = feeds ?: reload()
    private suspend fun <T> local(action: () -> T): T = localMutex.withLock { withContext(Dispatchers.IO) { action() } }

    companion object {
        @Volatile private var instance: PodcastRepository? = null
        fun get(context: Context): PodcastRepository = instance ?: synchronized(this) {
            instance ?: PodcastRepository(context.applicationContext).also { instance = it }
        }
    }
}

internal fun isUnmetered(context: Context, requested: Network? = null): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = requested ?: manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}
