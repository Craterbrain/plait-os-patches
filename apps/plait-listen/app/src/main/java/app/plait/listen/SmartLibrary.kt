package app.plait.listen

import androidx.media3.common.MediaItem
import android.os.Bundle
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal fun Audiobook.filterItem(state: BookState?): FilterItem {
    val status = when {
        state?.finished == true -> ListeningStatus.Finished
        state?.lastPlayed != null || state?.partId != null -> ListeningStatus.InProgress
        else -> ListeningStatus.NotStarted
    }
    return filterItem.copy(status = status, numbers = filterItem.numbers +
        (NumberField.Progress to (state?.let { progress(it) * 100 } ?: 0f).toLong()))
}

internal sealed interface SmartEntry {
    val key: String
    val title: String
    val description: String?
    val item: FilterItem
    val stats: FilterStats

    data class Song(val track: Track, override val stats: FilterStats) : SmartEntry {
        override val key get() = track.id
        override val title get() = track.title
        override val description get() = track.artist
        override val item get() = track.filterItem
    }

    data class Book(val book: Audiobook, val state: BookState?) : SmartEntry {
        override val key get() = "book:${book.id}"
        override val title get() = book.title
        override val description get() = book.author
        override val item = book.filterItem(state)
        override val stats = FilterStats(lastPlayed = state?.lastPlayed)
    }

    data class Episode(val episode: PodcastEpisode, val show: PodcastShow) : SmartEntry {
        override val key get() = "podcast:${episode.id}"
        override val title get() = episode.title
        override val description get() = show.title
        override val item = episode.filterItem(show)
        override val stats get() = EMPTY_STATS
    }
}

internal suspend fun evaluatePlaylists(
    playlists: List<Playlist>,
    library: Library?,
    stats: Map<String, FilterStats>,
    books: List<Audiobook>,
    bookStates: Map<String, BookState>,
    podcasts: PodcastCatalog?,
    requested: Long? = null,
): Map<Long, List<SmartEntry>> {
    val scope = coroutineContext
    val entries = smartEntries(library, stats, books, bookStates, podcasts)
    return evaluatePlaylistMemberships(playlists, entries, System.currentTimeMillis(),
        SmartEntry::key, SmartEntry::item, SmartEntry::stats, requested) { scope.ensureActive() }
}

internal suspend fun smartEntries(
    library: Library?,
    stats: Map<String, FilterStats>,
    books: List<Audiobook>,
    bookStates: Map<String, BookState>,
    podcasts: PodcastCatalog?,
): List<SmartEntry> {
    val scope = coroutineContext
    val shows = podcasts?.shows.orEmpty().associateBy { it.id }
    return buildList<SmartEntry> {
        for (track in library?.tracks.orEmpty()) {
            scope.ensureActive()
            add(SmartEntry.Song(track, stats[track.id] ?: EMPTY_STATS))
        }
        for (book in books) add(SmartEntry.Book(book, bookStates[book.id]))
        for (episode in podcasts?.episodes.orEmpty()) {
            scope.ensureActive()
            shows[episode.showId]?.let { show -> add(SmartEntry.Episode(episode, show)) }
        }
    }
}

private const val SMART_QUEUE = "app.plait.listen.smartQueue"
internal val MediaItem.smartQueue get() = mediaMetadata.extras?.getBoolean(SMART_QUEUE) == true
internal val MediaItem.preserveMusicResume get() = !isSpoken && !smartQueue

internal fun SmartEntry.queueItem(): MediaItem? {
    val item = when (this) {
        is SmartEntry.Song -> track.mediaItem()
        is SmartEntry.Episode -> episode.mediaItem(show).let { item ->
            if (episode.serverKey == null) item else item.forQueue("abs-smart", episode.resumeOffset, show.settings.speedStep, show.settings.skipSilence)
        }
        is SmartEntry.Book -> return null
    }
    return item.inSmartQueue()
}

internal fun MediaItem.inSmartQueue(): MediaItem = buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(
    Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply { putBoolean(SMART_QUEUE, true) },
).build()).build()

