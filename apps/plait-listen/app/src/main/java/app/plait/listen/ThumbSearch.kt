package app.plait.listen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.plait.design.*
import java.util.Locale

internal enum class LibrarySection(val label: String, val icon: Int) {
    Music("Music", PlaitIcon.Music), Books("Books", PlaitIcon.Book),
    Podcasts("Podcasts", PlaitIcon.Podcasts), Playlists("Playlists", PlaitIcon.QueueMusic);

    val tag get() = label.lowercase(Locale.ROOT)
}

internal const val SEARCH_PREVIEW_LIMIT = 4

internal data class RankedSearchSection<T>(val category: LibrarySection, val count: Int, val rows: List<T>)

internal fun <T> rankSearchSections(
    matches: Map<LibrarySection, List<T>>, origin: LibrarySection, only: LibrarySection?, score: (T) -> Int,
): List<RankedSearchSection<T>> = matches.entries.asSequence()
    .filter { it.value.isNotEmpty() && (only == null || it.key == only) }
    .map { (category, results) -> category to results.map { score(it) to it }.sortedByDescending { it.first } }
    .sortedWith(compareByDescending<Pair<LibrarySection, List<Pair<Int, T>>>> { it.first == origin }
        .thenByDescending { it.second.first().first }.thenBy { it.first.ordinal })
    .map { (category, results) ->
        RankedSearchSection(category, results.size, results.asSequence().map { it.second }
            .take(if (only == null) SEARCH_PREVIEW_LIMIT else results.size).toList())
    }.toList()

internal fun searchMatchScore(title: String, text: FilterText, words: List<String>): Int {
    if (words.isEmpty()) return 0
    val name = normalizeSearch(title)
    val query = words.joinToString(" ")
    val titleScore = when {
        name == query -> 200
        name.startsWith(query) -> 100
        query in name -> 60
        else -> 0
    }
    return titleScore + words.sumOf<String> { word ->
        when {
            name.startsWith(word) -> 12
            word in name -> 8
            text.any { it.startsWith(word) } -> 4
            else -> 1
        }
    }
}

internal sealed interface SearchHit {
    val title: String
    val text: FilterText
    data class Song(val song: Track) : SearchHit {
        override val title get() = song.title
        override val text get() = song.filterItem.text
    }
    data class Book(val book: Audiobook) : SearchHit {
        override val title get() = book.title
        override val text get() = book.filterItem(null).text
    }
    data class Show(val show: PodcastShow) : SearchHit {
        override val title get() = show.title
        override val text get() = show.filterText
    }
    data class Episode(val episode: PodcastEpisode, val show: PodcastShow?) : SearchHit {
        override val title get() = episode.title
        override val text get() = episode.filterItem(show).text
    }
    data class PlaylistHit(val playlist: Playlist) : SearchHit {
        override val title get() = playlist.name
        override val text get() = playlist.filterText
    }
}

@Composable
internal fun ThumbSearchScreen(
    modifier: Modifier, search: LibrarySearch, origin: LibrarySection, only: LibrarySection?,
    sections: List<RankedSearchSection<SearchHit>>?, select: (SearchHit) -> Unit,
    seeMore: (LibrarySection) -> Unit, close: () -> Unit, filterOptions: () -> Unit = {},
    compactIme: Boolean = false, hasChips: Boolean = true, chips: @Composable RowScope.() -> Unit,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    val scroller = key(only) { rememberLazyListState() }
    LaunchedEffect(Unit) {
        requester.requestFocus()
        keyboard?.show()
    }
    LaunchedEffect(scroller) {
        snapshotFlow { scroller.isScrollInProgress }.collect { scrolling ->
            if (scrolling) keyboard?.hide()
        }
    }
    Column(modifier.consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)).imePadding()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().then(if (only == null) Modifier else Modifier.testTag("search_section_${only.tag}")),
            state = scroller, contentPadding = PaddingValues(bottom = 12.dp)) {
            // Thumb reach: with no source or token chips, Filter options lives in the dock by the field (below),
            // so a lone sort chip never takes a 40 dp row from the results.
            if (hasChips) item("sources") {
                PlaitChipStrip(40.dp, Modifier.testTag("top_chips"), trailing = { PlaitStripIcon(PlaitIcon.Sort, "Filter options", filterOptions) }, content = chips)
            }
            if (search.query.isBlank()) return@LazyColumn
            if (sections == null) {
                item("loading") { SectionLabel("Searching…") }
            } else if (sections.isEmpty()) {
                item("empty") { SectionLabel("No matches") }
            } else if (only != null) {
                val results = sections.single().rows
                itemsIndexed(results) { index, hit ->
                    Box(Modifier.padding(horizontal = 12.dp)) {
                        PlaitGroupedRow(index, results.lastIndex) {
                            SearchHitRow(hit) {
                                focus.clearFocus()
                                keyboard?.hide()
                                select(hit)
                            }
                        }
                    }
                }
            } else for (section in sections) {
                item(section.category) {
                    Column(Modifier.testTag("search_section_${section.category.tag}")) {
                        if (only == null) SectionLabel(section.category.label +
                            if (section.category == origin) " · from this tab" else "")
                        SettingsGroup {
                            section.rows.forEach { hit -> row {
                                SearchHitRow(hit) {
                                    focus.clearFocus()
                                    keyboard?.hide()
                                    select(hit)
                                }
                            } }
                            if (section.count > section.rows.size) row {
                                Text("See more ${section.category.tag} (${section.count})",
                                    Modifier.testTag("see_more_${section.category.tag}").fillMaxWidth()
                                        .clickable {
                                            keyboard?.hide()
                                            seeMore(section.category)
                                        }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 14.dp),
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .navigationBarsPadding().padding(horizontal = 12.dp, vertical = if (compactIme) 0.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(PlaitIcon.Close, "Close search") {
                focus.clearFocus()
                keyboard?.hide()
                close()
            }
            PlaitSearchField(search.query, { search.query = it }, "Search library",
                Modifier.weight(1f).height(48.dp).focusRequester(requester).testTag("search_field"))
            if (!hasChips) PlaitStripIcon(PlaitIcon.Sort, "Filter options", filterOptions)
        }
    }
}

@Composable
private fun SearchHitRow(hit: SearchHit, open: () -> Unit) {
    when (hit) {
        is SearchHit.Song -> ListRow(hit.title, subtitle = listOfNotNull(hit.song.artist, hit.song.album).joinToString(" · "),
            lead = { CoverArt(hit.song.coverUri, size = 40.dp) }, onClick = open)
        is SearchHit.Book -> ListRow(hit.title, subtitle = hit.book.author,
            lead = { CoverArt(hit.book.artUri, size = 40.dp, fallbackIcon = PlaitIcon.Book, embeddedAudio = true) }, onClick = open)
        is SearchHit.Show -> ListRow(hit.title, subtitle = listOfNotNull("Show", hit.show.author).joinToString(" · "),
            lead = { PodcastCover(hit.show.image) }, onClick = open)
        is SearchHit.Episode -> ListRow(hit.title, subtitle = hit.show?.title,
            lead = { PodcastCover(hit.episode.image, hit.show?.image) }, onClick = open)
        is SearchHit.PlaylistHit -> ListRow(hit.title, subtitle = hit.playlist.sourceName ?: "Smart".takeIf { hit.playlist.smart != null },
            lead = { TonalTile(PlaitIcon.QueueMusic) }, onClick = open)
    }
}
