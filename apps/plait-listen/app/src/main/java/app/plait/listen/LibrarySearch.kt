package app.plait.listen

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal enum class QuickFilter(val label: String, val rule: FilterRule, val exclusiveGroup: Int = 0) {
    RecentlyAdded("Recently added", FilterRule.Number(NumberField.AddedAge, NumberOperator.InLast, 30 * DAY_MILLIS)),
    MostPlayed("Most played", FilterRule.Number(NumberField.Played, NumberOperator.Greater, 0), 1),
    NeverPlayed("Never played", FilterRule.Flag(FilterFlag.Unplayed), 1),
    BookInProgress("In progress", FilterRule.Status(ListeningStatus.InProgress), 2),
    NotStarted("Not started", FilterRule.Status(ListeningStatus.NotStarted), 2),
    Finished("Finished", FilterRule.Flag(FilterFlag.Finished), 2),
    New("New", FilterRule.Status(ListeningStatus.NotStarted), 3),
    PodcastInProgress("In progress", FilterRule.Status(ListeningStatus.InProgress), 3),
    Downloaded("Downloaded", FilterRule.Flag(FilterFlag.Downloaded)),
}

internal val musicQuickFilters = listOf(QuickFilter.RecentlyAdded, QuickFilter.MostPlayed, QuickFilter.NeverPlayed)
internal val bookQuickFilters = listOf(QuickFilter.BookInProgress, QuickFilter.NotStarted, QuickFilter.Finished)
internal val podcastQuickFilters = listOf(QuickFilter.New, QuickFilter.PodcastInProgress, QuickFilter.Downloaded)

internal class LibrarySearch(query: String = "", choices: Int = 0) {
    var query by mutableStateOf(query)
    private var choices by mutableIntStateOf(choices)

    val parsed by derivedStateOf { parseFilter(this.query) }
    val selected by derivedStateOf { QuickFilter.entries.filter { this.choices and (1 shl it.ordinal) != 0 } }
    val criteria by derivedStateOf {
        SearchCriteria(
            FilterRuleSet(parsed.rules + selected.map { it.rule }),
            mostPlayedFirst = QuickFilter.MostPlayed in selected,
        )
    }

    fun toggle(filter: QuickFilter) {
        val bit = 1 shl filter.ordinal
        if (choices and bit != 0) {
            choices = choices and bit.inv()
        } else {
            val group = filter.exclusiveGroup
            if (group != 0) QuickFilter.entries.filter { it.exclusiveGroup == group }.forEach {
                choices = choices and (1 shl it.ordinal).inv()
            }
            choices = choices or bit
        }
    }

    companion object {
        val saver = listSaver<LibrarySearch, Any>(
            save = { listOf(it.query, it.choices) },
            restore = { LibrarySearch(it[0] as String, it[1] as Int) },
        )
    }
}

@Composable
internal fun rememberLibrarySearch(): LibrarySearch = rememberSaveable(saver = LibrarySearch.saver) { LibrarySearch() }

internal data class SearchCriteria(val ruleSet: FilterRuleSet, val mostPlayedFirst: Boolean) {
    val active get() = ruleSet.rules.isNotEmpty()
    val usesHistory get() = ruleSet.rules.any {
        when (it) {
            is FilterRule.Number -> it.field in historyFields
            is FilterRule.Flag -> it.flag in listOf(FilterFlag.Unplayed, FilterFlag.Rated)
            else -> false
        }
    }
}

private val historyFields = setOf(NumberField.Played, NumberField.Skipped, NumberField.Rating,
    NumberField.AddedAge, NumberField.LastPlayedAge, NumberField.LastSkipped, NumberField.RecentPlays)

internal data class MusicSearchResults(val tracks: List<Track>, val albums: List<Album>, val artists: List<Artist>)

internal suspend fun searchMusic(
    library: Library, criteria: SearchCriteria, stats: Map<String, FilterStats>, groupResults: Boolean,
): MusicSearchResults {
    if (!criteria.active) return MusicSearchResults(library.tracks, library.albums, library.artists)
    val filter = PreparedFilter(criteria.ruleSet, System.currentTimeMillis())
    val scope = coroutineContext
    val matches = library.tracks.filter { song ->
        scope.ensureActive()
        filter.matches(song.filterItem, stats[song.id] ?: EMPTY_STATS)
    }
    val tracks = if (criteria.mostPlayedFirst) matches.sortedByDescending { stats[it.id]?.plays ?: 0 } else matches
    if (!groupResults) return MusicSearchResults(tracks, emptyList(), emptyList())
    val groups = Library(matches)
    if (!criteria.mostPlayedFirst) return MusicSearchResults(tracks, groups.albums, groups.artists)
    fun total(tracks: List<Track>) = tracks.sumOf { stats[it.id]?.plays ?: 0 }
    return MusicSearchResults(tracks, groups.albums.sortedByDescending { total(it.tracks) },
        groups.artists.sortedByDescending { total(it.tracks) })
}

internal suspend fun searchBooks(
    books: List<Audiobook>, states: Map<String, BookState>, criteria: SearchCriteria,
): List<Audiobook> {
    if (!criteria.active) return books
    val filter = PreparedFilter(criteria.ruleSet, System.currentTimeMillis())
    val scope = coroutineContext
    return books.filter { book ->
        scope.ensureActive()
        val state = states[book.id]
        filter.matches(book.filterItem(state), FilterStats(lastPlayed = state?.lastPlayed))
    }
}

internal suspend fun searchPodcasts(catalog: PodcastCatalog, criteria: SearchCriteria): PodcastCatalog {
    if (!criteria.active) return catalog
    val filter = PreparedFilter(criteria.ruleSet, System.currentTimeMillis())
    val shows = catalog.shows.associateBy { it.id }
    val scope = coroutineContext
    val episodes = catalog.episodes.filter { episode ->
        scope.ensureActive()
        filter.matches(episode.filterItem(shows[episode.showId]))
    }
    val matchedShows = episodes.mapTo(HashSet()) { it.showId }
    return PodcastCatalog(
        catalog.shows.filter { it.id in matchedShows || filter.matches(FilterItem(it.filterText, MediaKind.Podcast)) },
        episodes,
    )
}

internal suspend fun searchPlaylists(
    playlists: List<Playlist>, library: Library?, criteria: SearchCriteria, stats: Map<String, FilterStats>,
    smartResults: Map<Long, List<SmartEntry>> = emptyMap(),
): List<Playlist> {
    if (!criteria.active) return playlists
    val filter = PreparedFilter(criteria.ruleSet, System.currentTimeMillis())
    val scope = coroutineContext
    return playlists.filter { playlist ->
        scope.ensureActive()
        val title = normalizeSearch(playlist.name)
        filter.matches(FilterItem(playlist.filterText)) ||
            if (playlist.smart != null) smartResults[playlist.id].orEmpty().any { entry ->
                scope.ensureActive()
                filter.matches(entry.item, entry.stats, title)
            } else playlist.trackIds.any { id ->
                scope.ensureActive()
                val song = library?.track(id) ?: return@any false
                filter.matches(song.filterItem, stats[id] ?: EMPTY_STATS, title)
            }
    }
}

/** Keep the visible rows during a new lookup so typing does not reset the list on every key. */
@Composable
internal fun <T> searchResult(vararg inputs: Any?, match: suspend () -> T): T? =
    produceState<T?>(null, *inputs) { value = withContext(Dispatchers.Default) { match() } }.value

@Composable
internal fun rememberFilterStats(database: ListenDatabase, revision: Long, library: Library?): Map<String, FilterStats>? {
    // Keep the last snapshot while a newer one loads, so unrelated lists do not flicker on playback changes.
    return produceState<Map<String, FilterStats>?>(null, database, revision, library) {
        value = withContext(Dispatchers.IO) {
            val scan = coroutineContext
            try {
                val stored = database.filterStats { scan.ensureActive() }.toMutableMap()
                for (track in library?.let { it.tracks + it.alternate }.orEmpty()) {
                    scan.ensureActive()
                    if (track.remoteMusic != null || track.alsoOn.isNotEmpty()) stored[track.id] = trackFilterStats(track, stored[track.id] ?: FilterStats())
                }
                stored
            } catch (e: SQLiteException) {
                Log.e("LibrarySearch", "Could not read play history", e)
                emptyMap()
            }
        }
    }.value
}
