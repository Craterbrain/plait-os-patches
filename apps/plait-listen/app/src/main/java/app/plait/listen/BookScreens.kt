package app.plait.listen

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.plait.design.*
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
internal fun BookList(
    books: List<Audiobook>,
    states: Map<String, BookState>,
    listState: LazyListState,
    play: (Audiobook) -> Unit,
    menu: (Audiobook) -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    // With server books in the list, local copies say "This device" so a book on both doesn't look like a duplicate.
    val mixedSources = books.any { it.serverKey != null } && books.any { it.serverKey == null }
    LazyColumn(
        modifier.fillMaxSize(), state = listState,
        contentPadding = PaddingValues(12.dp),
    ) {
        if (header != null) item(key = "header", contentType = "header") { header() }
        itemsIndexed(books, key = { _, book -> book.id }) { index, book ->
            val state = states[book.id] ?: BookState()
            val progress = book.progress(state)
            val label = when {
                state.finished -> "Finished"
                state.partId == null -> "Not started"
                book.duration <= 0 -> "In progress"
                else -> "${(progress * 100).toInt()}% played"
            }
            PlaitGroupedRow(index, books.lastIndex, inset = 84.dp) {
                ListRow(
                    title = book.title,
                    subtitle = listOfNotNull(book.author, book.source.takeIf { book.serverKey != null || mixedSources }, book.series).joinToString(" · "),
                    lead = { CoverArt(book.artUri, size = 56.dp, fallbackIcon = PlaitIcon.Book, embeddedAudio = true) },
                    meta = label,
                    modifier = Modifier.combinedClickable(
                        onClick = { play(book) }, onLongClick = { menu(book) }, onLongClickLabel = "Book options",
                    ),
                )
                PlaitProgressBar(progress, Modifier.padding(start = 82.dp, end = 16.dp, bottom = 12.dp)
                    .height(4.dp).semantics { contentDescription = "Book progress" })
            }
        }
    }
}

@Composable
internal fun BookMenu(
    book: Audiobook,
    state: BookState,
    dismiss: () -> Unit,
    options: (() -> Unit)?,
    startOver: () -> Unit,
    finish: (() -> Unit)?,
    findDetails: (() -> Unit)?,
    findCover: (() -> Unit)?,
    download: Pair<String, () -> Unit>? = null,
    bookmark: (() -> Unit)? = null,
    saveToFile: (() -> Unit)?,
    undoSave: (() -> Unit)?,
    revertDetails: (() -> Unit)?,
) {
    PlaitScrollSheet(dismiss) {
        val subtitle = listOfNotNull(book.author, book.narrator?.let { "Narrated by $it" }).joinToString(" · ")
        MenuHeader(book.title, subtitle, book.artUri, fallbackIcon = PlaitIcon.Book, embeddedAudio = true)
        SettingsGroup(sidePadding = 0.dp) {
            if (options != null) row { SettingsRow("Playback settings", icon = PlaitIcon.Speed, onClick = options) }
            if (findCover != null) row { SettingsRow("Find cover", icon = PlaitIcon.Search, onClick = findCover) }
            if (findDetails != null) row { SettingsRow("Find details", icon = PlaitIcon.Search, onClick = findDetails) }
            if (bookmark != null) row { SettingsRow("Add bookmark", icon = PlaitIcon.Star, onClick = bookmark) }
            if (download != null) row { SettingsRow(download.first, icon = PlaitIcon.Download, onClick = download.second) }
            if (revertDetails != null) row { SettingsRow("Revert to file details", icon = PlaitIcon.Restart, onClick = revertDetails) }
            if (saveToFile != null) row { SettingsRow("Save to file", icon = PlaitIcon.Edit, onClick = saveToFile) }
            if (undoSave != null) row { SettingsRow("Undo save to file", icon = PlaitIcon.Restart, onClick = undoSave) }
            row { SettingsRow("Start over", icon = PlaitIcon.Restart, chevron = false, onClick = startOver) }
            if (!state.finished && finish != null) row { SettingsRow("Mark as finished", icon = PlaitIcon.Check, chevron = false, onClick = finish) }
        }
    }
}

internal fun speedLabel(step: Int): String =
    NumberFormat.getNumberInstance().apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }.format(step / 10.0) + "×"

@Composable
internal fun BookOptionsSheet(state: BookState, dismiss: () -> Unit, save: (Int, Boolean) -> Unit) {
    var speed by remember { mutableFloatStateOf(state.speedStep.toFloat()) }
    var silence by remember { mutableStateOf(state.skipSilence) }
    PlaitScrollSheet(dismiss, title = "Playback settings") {
        SettingsGroup(sidePadding = 0.dp) {
            row {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text("Speed · ${speedLabel(speed.roundToInt())}", style = MaterialTheme.typography.bodyLarge)
                    PlaitSlider(speed, { speed = it }, Modifier.fillMaxWidth().semantics { contentDescription = "Playback speed" },
                        range = 5f..30f, steps = 24)
                }
            }
            row { SwitchRow("Skip silence", silence, { silence = it }) }
        }
        PlaitFilledButton(onClick = { save(speed.roundToInt(), silence) }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
    }
}

@Composable
internal fun ChapterSheet(
    chapters: List<Chapter>, part: Int, position: Long, dismiss: () -> Unit,
    partDurations: List<Long> = emptyList(), skipped: List<SponsorSegment> = emptyList(), seek: (Chapter) -> Unit,
) {
    val current = activeChapterIndex(chapters, part, position)
    PlaitSheet(dismiss, title = "Chapters") {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
            chapterRows(chapters, current, partDurations, skipped, seek)
        }
    }
}

internal fun LazyListScope.chapterRows(
    chapters: List<Chapter>, current: Int = -1, partDurations: List<Long> = emptyList(),
    skipped: List<SponsorSegment> = emptyList(), seek: (Chapter) -> Unit,
) {
    val offsets = partDurations.runningFold(0L, Long::plus)
    itemsIndexed(chapters) { index, chapter ->
        val links = LocalUriHandler.current
        PlaitGroupedRow(index, chapters.lastIndex) {
            ListRow(
                chapter.title,
                lead = { TonalTile(if (index == current) PlaitIcon.Play else PlaitIcon.List) },
                meta = elapsedTime(offsets.getOrElse(chapter.part) { 0L } + chapter.start),
                emphasized = index == current,
                onClick = { seek(chapter) },
                trailing = if (chapter.link != null || skipped.any { it.start == chapter.start }) ({
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (skipped.any { it.start == chapter.start }) StateChip("Skipped", Tone.Neutral)
                        chapter.link?.let { url -> PlaitActionChip("Link", { runCatching { links.openUri(url) } }) }
                    }
                }) else null,
            )
        }
    }
}

@Composable
internal fun BookFolderSettings(
    folders: Set<String>,
    names: Map<String, String?>,
    add: () -> Unit,
    writePermissions: Set<String>,
    allowWrite: (String, Boolean) -> Unit,
    remove: (String) -> Unit,
) {
    SectionLabel("Book folders")
    SettingsGroup {
        row { SettingsRow("Add book folder", icon = PlaitIcon.NewFolder, onClick = add) }
        folders.sorted().forEach { uri ->
            row {
                val name = names[uri]
                SettingsRow(
                    title = name ?: android.net.Uri.parse(uri).lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
                        ?: "Book folder",
                    subtitle = "Folder unavailable".takeIf { uri in names && name == null },
                    icon = PlaitIcon.Folder,
                    trailing = { PlaitActionChip("Remove", { remove(uri) }) },
                )
            }
            row {
                SwitchRow("Allow saving details to files", uri in writePermissions, { allowWrite(uri, it) },
                    subtitle = names[uri])
            }
        }
    }
}
