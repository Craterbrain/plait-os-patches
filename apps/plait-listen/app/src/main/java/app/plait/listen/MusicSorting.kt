package app.plait.listen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.plait.design.PlaitFilterChip
import app.plait.design.PlaitScrollSheet
import app.plait.design.SectionLabel
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow

internal val librarySortFields = listOf(
    SmartField.Title, SmartField.Artist, SmartField.Album, SmartField.Genre, SmartField.Year,
    SmartField.Added, SmartField.Duration, SmartField.Played, SmartField.LastPlayed, SmartField.Rating,
)

internal data class MusicGenre(val name: String, val tracks: List<Track>) {
    val key get() = "genre:${normalizeSearch(name)}"
}

internal fun musicGenres(tracks: List<Track>): List<MusicGenre> =
    tracks.groupBy { it.filterItem.text[TextField.Genre] }
        .mapNotNull { (key, songs) -> key?.let { it to MusicGenre(songs.first().metadata.genre.orEmpty(), songs) } }
        .sortedBy { it.first }.map { it.second }

internal class MusicOrder(private val sort: SmartSort, private val stats: Map<String, FilterStats>) {
    private data class Row<T>(val value: T, val id: String, val item: FilterItem, val stats: FilterStats)

    fun songGroups(tracks: List<Track>): List<MusicGroup<Track>> {
        val sorted = sortSmartEntries(tracks, sort, 0, Track::id, Track::filterItem, { stats[it.id] ?: EMPTY_STATS })
        return musicGroups(sorted) { label(listOf(it), it.artist) }
    }

    fun albumGroups(albums: List<Album>) = musicGroups(
        collections(albums, Album::key, Album::title, Album::artist, Album::tracks),
    ) { label(it.tracks, it.artist) }

    fun artistGroups(artists: List<Artist>) = musicGroups(
        collections(artists, Artist::key, Artist::name, Artist::name, Artist::tracks),
    ) { label(it.tracks, it.name) }

    private fun <T> collections(
        groups: List<T>, id: (T) -> String, title: (T) -> String, artist: (T) -> String?, tracks: (T) -> List<Track>,
    ): List<T> {
        val rows = groups.map { group ->
            val songs = tracks(group)
            val history = songs.mapNotNull { stats[it.id] }
            val tags = FilterText(mapOf(
                TextField.Title to title(group), TextField.Artist to artist(group),
                TextField.Album to songs.mapNotNull { it.album }.minByOrNull(::normalizeSearch),
                TextField.Genre to songs.mapNotNull { it.metadata.genre }.minByOrNull(::normalizeSearch),
            ))
            val songRatings = history.filter { it.rated || it.rating != 0L }
            Row(group, id(group), FilterItem(tags, MediaKind.Music,
                year = songs.mapNotNull { it.filterItem.year }.minOrNull(),
                added = songs.mapNotNull { it.filterItem.added }.maxOrNull(),
                duration = songs.sumOf { it.duration }),
                FilterStats(plays = history.sumOf { it.plays }, lastPlayed = history.mapNotNull { it.lastPlayed }.maxOrNull(),
                    rated = songRatings.isNotEmpty(),
                    rating = if (songRatings.isEmpty()) 0 else songRatings.sumOf { it.rating * 100 } / songRatings.size),
            )
        }
        return sortSmartEntries(rows, sort, 0, { it.id }, { it.item }, { it.stats }).map { it.value }
    }

    private fun label(tracks: List<Track>, artist: String?): String? = when (sort.field) {
        SmartField.Genre -> tracks.mapNotNull { it.metadata.genre }.minByOrNull(::normalizeSearch) ?: "Unknown genre"
        SmartField.Artist -> artist ?: "Unknown artist"
        SmartField.Album -> tracks.mapNotNull { it.album }.minByOrNull(::normalizeSearch) ?: "Unknown album"
        SmartField.Year -> tracks.mapNotNull { it.metadata.year }.minOrNull()?.toString() ?: "Unknown year"
        else -> null
    }
}

internal data class MusicGroup<T>(val label: String?, val entries: List<T>, val start: Int)

internal fun <T> musicGroups(entries: List<T>, label: (T) -> String?): List<MusicGroup<T>> {
    val groups = mutableListOf<MusicGroup<T>>()
    var start = 0
    while (start < entries.size) {
        val title = label(entries[start])
        val normalized = title?.let(::normalizeSearch)
        var end = start + 1
        while (end < entries.size && label(entries[end])?.let(::normalizeSearch) == normalized) end++
        groups.add(MusicGroup(title, entries.subList(start, end), start))
        start = end
    }
    return groups
}

@Composable
internal fun MusicGroupHeader(title: String) {
    SectionLabel(title, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .padding(bottom = 4.dp))
}

@Composable
internal fun MusicSortSheet(current: SmartSort, dismiss: () -> Unit, change: (SmartSort) -> Unit) {
    PlaitScrollSheet(dismiss, title = "Sort by") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (direction in listOf(SmartDirection.Ascending, SmartDirection.Descending)) {
                PlaitFilterChip(direction.label, current.direction == direction,
                    { change(current.copy(direction = direction)) }, Modifier.minimumInteractiveComponentSize())
            }
        }
        SettingsGroup(sidePadding = 0.dp) {
            librarySortFields.forEach { field ->
                row { SettingsRow(field.label, value = if (current.field == field) "Selected" else null,
                    chevron = false, onClick = { change(current.copy(field = field)) }) }
            }
        }
    }
}
