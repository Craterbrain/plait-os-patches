package app.plait.listen

import androidx.compose.ui.platform.testTag

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import app.plait.design.*

@Preview(name = "Pixel portrait", widthDp = 448, heightDp = 997)
@Preview(name = "Pixel landscape", widthDp = 997, heightDp = 448)
private annotation class PixelThumbPreview

internal data class LibraryPreviewState(val section: LibrarySection, val collapsed: Boolean, val mini: Boolean = true)

internal class LibraryPreviewProvider : PreviewParameterProvider<LibraryPreviewState> {
    override val values = LibrarySection.entries.asSequence().flatMap { section ->
        sequenceOf(LibraryPreviewState(section, false), LibraryPreviewState(section, true), LibraryPreviewState(section, false, false))
    }
}

private val sampleChapter = Chapter(0, 0, "Opening")
private val sampleBook = Audiobook("book", "Radio Book", "Test Author", "Test Narrator",
    listOf(BookPart("part", Uri.EMPTY, 90_000)), listOf(sampleChapter, Chapter(0, 45_000, "Chapter two")))
private val sampleShow = PodcastShow(1, "https://example.test/feed", "Longwave Radio", "Test Host", null, null, ShowSettings())
private val sampleEpisode = PodcastEpisode(2, 1, "Radio waves and Wi-Fi", "https://example.test/audio", "Episode notes",
    null, 80_000, null, null, null, null, EpisodeState.New, 0, null, null, false, chapters = listOf(sampleChapter))

private fun samplePlayback(kind: MediaKind = MediaKind.Music, playing: Boolean = true) = Playback(
    id = null, title = when (kind) {
        MediaKind.Book -> sampleBook.title
        MediaKind.Podcast -> sampleEpisode.title
        else -> "Radio sample"
    },
    artist = "Test artist", album = "Fixture album", playRequested = playing, moving = false, duration = 90_000,
    position = 30_000, seekable = true, next = true, previous = true, failed = false,
    bookId = "book".takeIf { kind == MediaKind.Book }, episodeId = 2L.takeIf { kind == MediaKind.Podcast },
)

@PixelThumbPreview
@Composable
private fun SectionPreview(@PreviewParameter(LibraryPreviewProvider::class) state: LibraryPreviewState) = PlaitTheme {
    Column(Modifier.fillMaxSize()) {
        ThumbLibraryTitle(state.section) {}
        PlaitChipStrip(if (state.collapsed) 0.dp else 40.dp, Modifier.testTag("top_chips"), trailing = { PlaitStripIcon(PlaitIcon.Sort, "Filter options") {} }) {
            val filters = when (state.section) {
                LibrarySection.Music -> listOf("Songs", "Albums", "Artists", "Genres", "Recently added")
                LibrarySection.Books -> listOf("In progress", "Not started", "Finished")
                LibrarySection.Podcasts -> listOf("New episodes", "In progress", "Downloaded")
                LibrarySection.Playlists -> emptyList()
            }
            if (state.section in listOf(LibrarySection.Podcasts, LibrarySection.Playlists)) PlaitStripNewChip {}
            filters.forEachIndexed { i, text -> PlaitStripChip(text, i == 0) {} }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
            item { SectionLabel(state.section.label) }
            items(20) { index ->
                PlaitGroupedRow(index, 19) {
                    ListRow("${state.section.label} sample ${index + 1}", subtitle = "Fixture",
                        lead = { TonalTile(state.section.icon) }, onClick = {})
                }
            }
        }
        val fraction = if (state.collapsed) 1f else 0f
        if (state.mini) MiniPlayer(samplePlayback(), null, false, false, {}, {}, false,
            if (state.collapsed) 48.dp else 64.dp, fraction)
        ThumbLibraryNav(state.section, if (state.collapsed) 56.dp else 80.dp, fraction, {}, {})
    }
}

internal data class SearchPreviewState(val only: LibrarySection?, val keyboard: Boolean, val query: String,
    val loading: Boolean = false, val empty: Boolean = false)

internal class SearchPreviewProvider : PreviewParameterProvider<SearchPreviewState> {
    override val values = sequenceOf(
        SearchPreviewState(null, true, ""), SearchPreviewState(null, false, "radio"), SearchPreviewState(null, true, "radio"),
        SearchPreviewState(LibrarySection.Books, false, "radio"), SearchPreviewState(LibrarySection.Books, true, "radio"),
        SearchPreviewState(null, true, "radio", loading = true), SearchPreviewState(null, false, "no matches", empty = true),
    )
}

@PixelThumbPreview
@Composable
private fun SearchPreview(@PreviewParameter(SearchPreviewProvider::class) state: SearchPreviewState) = PlaitTheme {
    val search = remember(state) { LibrarySearch(state.query) }
    val rows = remember {
        mapOf(
            LibrarySection.Books to List(6) { SearchHit.Book(sampleBook.copy(title = "Radio book ${it + 1}")) },
            LibrarySection.Podcasts to listOf(SearchHit.Show(sampleShow), SearchHit.Episode(sampleEpisode, sampleShow)),
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val keyboardHeight = if (landscape) 260.dp else 320.dp
        val compact = landscape && state.keyboard
        Column {
            if (!compact || state.only != null) Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.only != null) ActionTile(PlaitIcon.Back, "Back") {}
                Text(state.only?.let { "${it.label} · “${state.query}”" } ?: "Search", style = MaterialTheme.typography.headlineSmall)
            }
            ThumbSearchScreen(Modifier.weight(1f), search, LibrarySection.Books, state.only,
                if (state.loading) null else rankSearchSections(if (state.empty) emptyMap() else rows,
                    LibrarySection.Books, state.only) { 1 }, {}, {}, {}, compactIme = compact, hasChips = !compact) {
                PlaitStripChip("Books: All sources", false) {}
            }
            if (state.keyboard) Box(Modifier.fillMaxWidth().height(keyboardHeight).background(MaterialTheme.colorScheme.surfaceContainerHighest))
        }
    }
}

internal data class PlayerPreviewState(val kind: MediaKind, val playing: Boolean, val chapters: Boolean)

internal class PlayerPreviewProvider : PreviewParameterProvider<PlayerPreviewState> {
    override val values = MediaKind.entries.asSequence().flatMap { kind ->
        sequenceOf(PlayerPreviewState(kind, true, kind != MediaKind.Music), PlayerPreviewState(kind, false, false))
    }
}

@PixelThumbPreview
@Composable
private fun NowPlayingPreview(@PreviewParameter(PlayerPreviewProvider::class) state: PlayerPreviewState) = PlaitTheme {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        Column {
            PreviewDetailTitle("Now playing")
            NowPlaying(samplePlayback(state.kind, state.playing), null, interactive = false, sleepTimer = SleepTimer.Off,
                modifier = Modifier.weight(1f).fillMaxWidth(), togglePlayback = {}, openSleep = {}, openQueue = {},
                openChapters = if (state.chapters) ({}) else null, openRate = if (state.kind == MediaKind.Music) ({}) else null,
                book = sampleBook.takeIf { state.kind == MediaKind.Book },
                chapters = listOf(sampleChapter).takeIf { state.chapters }.orEmpty(), offloadActive = false,
                skipSilence = false, landscape = landscape, openBookOptions = {}, openAlbum = null)
        }
    }
}

internal data class ItemPreviewState(val book: Boolean, val playing: Boolean, val downloaded: Boolean)

internal class ItemPreviewProvider : PreviewParameterProvider<ItemPreviewState> {
    override val values = sequenceOf(
        ItemPreviewState(true, false, false), ItemPreviewState(true, true, true),
        ItemPreviewState(false, false, false), ItemPreviewState(false, true, true),
    )
}

@PixelThumbPreview
@Composable
private fun ItemPreview(@PreviewParameter(ItemPreviewProvider::class) state: ItemPreviewState) = PlaitTheme {
    Column(Modifier.fillMaxSize()) {
        PreviewDetailTitle(if (state.book) "Audiobook" else "Episode")
        if (state.book) BookPage(sampleBook, Modifier.weight(1f), chapter = {})
        else PodcastEpisodePage(sampleEpisode, sampleShow, Modifier.weight(1f), seek = {})
        PlaitPageBar(modifier = Modifier.testTag("fab_row"), actions = {
            if (!state.book) PlaitLabelTile("Notes", PlaitIcon.Info, {}, width = 40.dp, height = 40.dp)
            PlaitLabelTile(if (state.downloaded) "Remove download" else "Download", PlaitIcon.Download, {}, width = 40.dp, height = 40.dp)
            PlaitLabelTile(if (state.book) "Mark as finished" else "Mark as played", PlaitIcon.Check, {}, width = 40.dp, height = 40.dp)
        }, fab = { PlaybackFab(state.playing, {}, {}) })
        if (state.playing) MiniPlayer(samplePlayback(), null, false, false, {}, {}, false, 64.dp, 0f)
    }
}

@Composable
private fun PreviewDetailTitle(title: String) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        ActionTile(PlaitIcon.Back, "Back") {}
        Text(title, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.headlineSmall)
        ActionTile(PlaitIcon.MoreVert, "Options") {}
    }
}
