package app.plait.listen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.plait.design.*

/** A book series in the library: its books in reading order, each with its number in the series when known. */
internal data class BookSeries(val key: String, val name: String, val books: List<Audiobook>, val numbers: Map<String, String>) {
    /** The book to listen to next: the one in progress, else the first not finished, else the first. */
    fun next(states: Map<String, BookState>): Audiobook =
        books.firstOrNull { states[it.id]?.let { s -> !s.finished && s.partId != null } == true }
            ?: books.firstOrNull { states[it.id]?.finished != true } ?: books.first()

    fun lastPlayed(states: Map<String, BookState>) = books.maxOfOrNull { states[it.id]?.lastPlayed ?: 0L } ?: 0L
}

/** One series entry of a book: Audiobookshelf writes "Name #2", several joined with ", ". */
internal data class SeriesEntry(val name: String, val number: String?)

internal fun parseSeries(text: String?): List<SeriesEntry> =
    text?.split(", ")?.mapNotNull { part ->
        val match = Regex("""^(.*?)\s+#\s*([0-9][0-9.]*\S*)$""").find(part.trim())
        val name = (match?.groupValues?.get(1) ?: part).trim()
        name.takeIf(String::isNotEmpty)?.let { SeriesEntry(it, match?.groupValues?.get(2)) }
    }.orEmpty()

/**
 * The series folder of Audiobookshelf's layout (Audiobooks/<Author>/<Series>/<Title>/file), for books on this device
 * with no series from a server. Only when the book sits in its own folder under a series folder under the author.
 */
internal fun folderSeries(path: String?): String? {
    val parts = path?.split('/')?.filter(String::isNotBlank) ?: return null
    val root = parts.indexOfLast { it.equals("Audiobooks", true) || it.equals("Books", true) }
    if (root < 0 || parts.size - root != 5) return null
    return parts[root + 2].trim().takeIf(String::isNotEmpty)
}

/** The series in [books], most recently played first, then by name. A series needs at least one book. */
internal fun bookSeries(books: List<Audiobook>, states: Map<String, BookState>): List<BookSeries> {
    val members = linkedMapOf<String, Pair<String, MutableList<Pair<Audiobook, String?>>>>()
    for (book in books) {
        val entries = parseSeries(book.series).ifEmpty {
            listOfNotNull(folderSeries(book.parts.firstOrNull()?.path)?.let { SeriesEntry(it, null) })
        }
        for (entry in entries) {
            val key = entry.name.lowercase()
            members.getOrPut(key) { entry.name to mutableListOf() }.second += book to entry.number
        }
    }
    return members.map { (key, value) ->
        val (name, list) = value
        val ordered = list.distinctBy { it.first.id }.sortedWith(
            compareBy<Pair<Audiobook, String?>>({ it.second?.toDoubleOrNull() ?: Double.MAX_VALUE }, { it.first.title.lowercase() }))
        BookSeries("series:$key", name, ordered.map { it.first },
            ordered.mapNotNull { (book, number) -> number?.let { book.id to it } }.toMap())
    }.sortedWith(compareByDescending<BookSeries> { it.lastPlayed(states) }.thenBy { it.name.lowercase() })
}

private val SERIES_COVER = 104.dp

/** The row of series at the top of Books: a tile per series (its next book's cover) and More for the full list. */
@Composable
internal fun SeriesStrip(series: List<BookSeries>, states: Map<String, BookState>, open: (BookSeries) -> Unit, more: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Series", Modifier.weight(1f))
            PlaitActionChip("More", more, Modifier.padding(end = 8.dp))
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(series, key = { it.key }) { entry ->
                SeriesTile(entry, states, Modifier.width(SERIES_COVER)) { open(entry) }
            }
        }
    }
}

@Composable
private fun SeriesTile(series: BookSeries, states: Map<String, BookState>, modifier: Modifier, open: () -> Unit) {
    Column(modifier.clickable(role = Role.Button, onClick = open)) {
        CoverArt(series.next(states).artUri, size = SERIES_COVER, px = 320, fallbackIcon = PlaitIcon.Book, embeddedAudio = true)
        Text(series.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(seriesCount(series), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun seriesCount(series: BookSeries) = if (series.books.size == 1) "1 book" else "${series.books.size} books"

/** Every series, as rows. */
@Composable
internal fun SeriesListScreen(series: List<BookSeries>, states: Map<String, BookState>, modifier: Modifier, open: (BookSeries) -> Unit) {
    LazyColumn(modifier, contentPadding = PaddingValues(12.dp)) {
        itemsIndexed(series, key = { _, it -> it.key }) { index, entry ->
            val finished = entry.books.count { states[it.id]?.finished == true }
            PlaitGroupedRow(index, series.lastIndex, inset = 84.dp) {
                ListRow(
                    title = entry.name,
                    subtitle = listOfNotNull(entry.books.mapNotNull { it.author }.distinct().joinToString(", ").takeIf(String::isNotEmpty),
                        seriesCount(entry)).joinToString(" · "),
                    lead = { CoverArt(entry.next(states).artUri, size = 56.dp, fallbackIcon = PlaitIcon.Book, embeddedAudio = true) },
                    meta = if (finished > 0) "$finished finished" else null,
                    onClick = { open(entry) },
                )
            }
        }
    }
}
