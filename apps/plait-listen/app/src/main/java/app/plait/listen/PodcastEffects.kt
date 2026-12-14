package app.plait.listen

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.CancellationException

@Composable
internal fun rememberYouTubeMatches(
    context: Context,
    interactive: Boolean,
    lookupEpisode: PodcastEpisode?,
    lookupShow: PodcastShow?,
    ytdlnisPrefs: SharedPreferences,
    channelRevision: Int,
): List<YouTubeVideo> {
    val ytdlnisInstalled = remember(context, interactive) {
        try {
            context.packageManager.getPackageInfo(YTDLNIS_PACKAGE, 0)
            true
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }
    }
    val youtubeChannel = remember(lookupShow?.id, channelRevision) {
        lookupShow?.takeUnless { it.localOnly || it.serverName != null }?.let { ytdlnisPrefs.getString("channel:${it.id}", null) }
    }
    val channelVideos = remember { mutableMapOf<String, Pair<Long, List<YouTubeVideo>>>() }
    val matchKey = youtubeChannel to lookupEpisode?.id
    val matchedVideos by produceState<Pair<Pair<String?, Long?>, List<YouTubeVideo>>?>(null, matchKey, ytdlnisInstalled) {
        value = null
        val channel = youtubeChannel ?: return@produceState
        val episode = lookupEpisode ?: return@produceState
        if (!ytdlnisInstalled || episode.published == null) return@produceState
        try {
            val now = SystemClock.elapsedRealtime()
            val videos = channelVideos[channel]?.takeIf { now - it.first < 15 * 60_000 }?.second
                ?: youtubeVideos(channel).also { channelVideos[channel] = now to it }
            value = matchKey to matchYouTubeVideos(episode.title, lookupShow?.title.orEmpty(), episode.number, episode.published, videos)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed channel feed never interrupts listening or downloads from the podcast feed.
        }
    }
    return matchedVideos?.takeIf { it.first == matchKey && ytdlnisInstalled }?.second.orEmpty()
}

@Composable
internal fun LoadEpisodeChapters(podcasts: PodcastRepository, selected: PodcastEpisode?, notes: PodcastEpisode?) {
    for (episode in listOfNotNull(selected, notes).distinctBy { it.id }) {
        key(episode.id) {
            LaunchedEffect(episode.chapterKey) {
                try {
                    podcasts.loadChapters(episode.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("PodcastChapters", "Could not load episode chapters")
                }
            }
        }
    }
}
