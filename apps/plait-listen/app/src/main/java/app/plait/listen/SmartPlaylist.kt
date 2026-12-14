package app.plait.listen

import java.io.Serializable
import kotlin.random.Random

internal enum class SmartField(
    val label: String,
    val text: TextField? = null,
    val number: NumberField? = null,
    val flag: FilterFlag? = null,
) {
    Words("Any text", text = TextField.Words),
    Title("Title", text = TextField.Title),
    Artist("Artist", text = TextField.Artist),
    Album("Album", text = TextField.Album),
    AlbumArtist("Album artist", text = TextField.AlbumArtist),
    Genre("Genre", text = TextField.Genre),
    Author("Author", text = TextField.Author),
    Narrator("Narrator", text = TextField.Narrator),
    Show("Show", text = TextField.Show),
    EpisodeTitle("Episode title", text = TextField.EpisodeTitle),
    Year("Year", number = NumberField.Year),
    Added("Date added", number = NumberField.AddedAge),
    LastPlayed("Last played", number = NumberField.LastPlayedAge),
    Played("Play count", number = NumberField.Played),
    Skipped("Skip count", number = NumberField.Skipped),
    Duration("Duration", number = NumberField.Duration),
    Rating("Rating", number = NumberField.Rating),
    Type("Type"),
    Status("Listening status"),
    Unplayed("Unplayed", flag = FilterFlag.Unplayed),
    Finished("Finished", flag = FilterFlag.Finished),
    Downloaded("Downloaded", flag = FilterFlag.Downloaded),
    Explicit("Explicit", flag = FilterFlag.Explicit),
    Composer("Composer", text = TextField.Composer),
    Format("File format", text = TextField.Format),
    Folder("Folder", text = TextField.Folder),
    Source("Source", text = TextField.Source),
    Series("Series", text = TextField.Series),
    TrackNumber("Track number", number = NumberField.TrackNumber),
    DiscNumber("Disc number", number = NumberField.DiscNumber),
    ReleaseDate("Release date", number = NumberField.ReleaseDate),
    Bitrate("Bitrate (bps)", number = NumberField.Bitrate),
    SampleRate("Sample rate (Hz)", number = NumberField.SampleRate),
    FileSize("File size (bytes)", number = NumberField.FileSize),
    Modified("Date modified", number = NumberField.Modified),
    LastSkipped("Last skipped", number = NumberField.LastSkipped),
    RecentPlays("Recent play count", number = NumberField.RecentPlays),
    Season("Season", number = NumberField.Season),
    EpisodeNumber("Episode number", number = NumberField.EpisodeNumber),
    Published("Published date", number = NumberField.Published),
    Progress("Progress %", number = NumberField.Progress),
    Rated("Rated", flag = FilterFlag.Rated),
    Chapters("Has chapters", flag = FilterFlag.HasChapters),
    Membership("Playlist membership"),
    ;

    val date get() = number?.isDate == true
}

internal enum class SmartDirection { Ascending, Descending, Random }
internal enum class SmartLimitUnit { Items, Minutes, Hours, MB }
internal enum class SmartSelection(val label: String) {
    Random("Random"), MostPlayed("Most played"), LeastPlayed("Least played"),
    Added("Most recently added"), Played("Most recently played"), Rated("Highest rated"),
}
internal data class SmartSortKey(val field: SmartField, val direction: SmartDirection) : Serializable

internal data class SmartSort(
    val field: SmartField = SmartField.Title,
    val direction: SmartDirection = SmartDirection.Ascending,
    val seed: Long = Random.nextLong(),
    val thenBy: List<SmartSortKey> = emptyList(),
) : Serializable

internal data class SmartLimit(val unit: SmartLimitUnit, val amount: Int, val selection: SmartSelection? = null) : Serializable
internal data class SmartPlaylist(
    val ruleSet: FilterRuleSet,
    val sort: SmartSort,
    val limit: SmartLimit? = null,
    val hasUnknownRules: Boolean = false,
    val wholeAlbums: Boolean = false,
    val noDuplicates: Boolean = false,
    val skipUnrated: Boolean = false,
)

internal enum class BuiltInPlaylist(val title: String) {
    RecentlyAdded("Recently added"),
    MostPlayed("Most played"),
    NeverPlayed("Never played"),
    UnfinishedBooks("Unfinished books"),
    NewEpisodes("New episodes"),
    ;

    fun create(id: Long): Playlist {
        val music = FilterRule.Type(setOf(MediaKind.Music))
        val rules = when (this) {
            RecentlyAdded -> listOf(music, FilterRule.Number(NumberField.AddedAge, NumberOperator.InLast, 30 * DAY_MILLIS))
            MostPlayed -> listOf(music, FilterRule.Number(NumberField.Played, NumberOperator.Greater, 0))
            NeverPlayed -> listOf(music, FilterRule.Number(NumberField.Played, NumberOperator.Equal, 0))
            UnfinishedBooks -> listOf(FilterRule.Type(setOf(MediaKind.Book)), FilterRule.Flag(FilterFlag.Finished, false))
            NewEpisodes -> listOf(FilterRule.Type(setOf(MediaKind.Podcast)), FilterRule.Status(ListeningStatus.NotStarted))
        }
        val sortField = when (this) {
            RecentlyAdded -> SmartField.Added
            MostPlayed -> SmartField.Played
            else -> SmartField.Title
        }
        val sort = SmartSort(sortField,
            if (sortField == SmartField.Title) SmartDirection.Ascending else SmartDirection.Descending, id)
        return Playlist(id, title, emptyList(), SmartPlaylist(FilterRuleSet(rules), sort), builtin = name)
    }
}

/** Filters and sorts snapshots without mutating the source library or the stored rules. */
internal fun <T> evaluateSmartPlaylist(
    playlist: SmartPlaylist,
    entries: List<T>,
    now: Long,
    key: (T) -> String,
    item: (T) -> FilterItem,
    stats: (T) -> FilterStats,
    membership: (Long, String) -> Boolean? = { _, _ -> null },
    checkActive: () -> Unit = {},
): List<T> {
    if (playlist.hasUnknownRules) return emptyList()
    val filter = PreparedFilter(playlist.ruleSet, now)
    val eligible = entries.filter {
        checkActive()
        !playlist.skipUnrated || stats(it).rated || stats(it).rating != 0L
    }
    val matches = eligible.filter { entry ->
        checkActive()
        filter.matches(item(entry), stats(entry), membership = { membership(it, key(entry)) })
    }
    val albums = if (playlist.wholeAlbums) matches.mapNotNull { item(it).albumKey }.toSet() else emptySet()
    val matchedKeys = if (albums.isNotEmpty()) matches.mapTo(hashSetOf(), key) else emptySet()
    val expanded = if (albums.isEmpty()) matches else eligible.filter { key(it) in matchedKeys || item(it).albumKey in albums }
    val limit = playlist.limit
    val selection = when (limit?.selection) {
        SmartSelection.Random -> SmartSort(direction = SmartDirection.Random, seed = playlist.sort.seed)
        SmartSelection.MostPlayed -> SmartSort(SmartField.Played, SmartDirection.Descending)
        SmartSelection.LeastPlayed -> SmartSort(SmartField.Played, SmartDirection.Ascending)
        SmartSelection.Added -> SmartSort(SmartField.Added, SmartDirection.Descending)
        SmartSelection.Played -> SmartSort(SmartField.LastPlayed, SmartDirection.Descending)
        SmartSelection.Rated -> SmartSort(SmartField.Rating, SmartDirection.Descending)
        null -> playlist.sort
    }
    val ordered = sortSmartEntries(expanded, selection, now, key, item, stats)
    val seen = mutableMapOf<Pair<String, String>, java.util.TreeSet<Long>>()
    val distinct = if (!playlist.noDuplicates) ordered else ordered.filter {
        val media = item(it)
        val title = sortText(TextField.Words, media)
        val artist = sortText(TextField.Artist, media) ?: sortText(TextField.Author, media) ?: sortText(TextField.Show, media)
        val duration = media.duration
        if (title == null || artist == null || duration == null) true
        else {
            val durations = seen.getOrPut(title to artist) { java.util.TreeSet() }
            val duplicate = durations.ceiling(duration - 2_000)?.let { previous -> previous <= duration + 2_000 } == true
            if (!duplicate) durations.add(duration)
            !duplicate
        }
    }
    if (limit == null) return distinct
    val batches = if (playlist.wholeAlbums) {
        distinct.groupBy { item(it).albumKey?.let { album -> "album:$album" } ?: "item:${key(it)}" }.values
    } else distinct.map(::listOf)
    val multiplier = when (limit.unit) {
        SmartLimitUnit.Items -> 1L
        SmartLimitUnit.Minutes -> 60_000L
        SmartLimitUnit.Hours -> 3_600_000L
        SmartLimitUnit.MB -> 1_000_000L
    }
    var remaining = limit.amount * multiplier
    val selected = buildList {
        for (batch in batches) {
            checkActive()
            val costs = batch.mapNotNull {
                when (limit.unit) {
                    SmartLimitUnit.Items -> 1L
                    SmartLimitUnit.Minutes, SmartLimitUnit.Hours -> item(it).duration
                    SmartLimitUnit.MB -> item(it).numbers[NumberField.FileSize]
                }
            }
            val cost = costs.sum()
            val padAlbum = playlist.wholeAlbums && batch.size > 1 && remaining > 0
            if (costs.size == batch.size && cost > 0 && (cost <= remaining || padAlbum)) {
                addAll(batch)
                remaining -= cost
            }
        }
    }
    return sortSmartEntries(selected, playlist.sort, now, key, item, stats)
}

internal fun <T> sortSmartEntries(
    entries: List<T>, sort: SmartSort, now: Long,
    key: (T) -> String, item: (T) -> FilterItem, stats: (T) -> FilterStats,
): List<T> {
    if (sort.direction == SmartDirection.Random) {
        return entries.sortedWith(compareBy<T> { stableRank(sort.seed, key(it)) }.thenBy(key))
    }
    val keys = listOf(SmartSortKey(sort.field, sort.direction)) + sort.thenBy.take(3)
    val indexed = entries.map { entry ->
        val id = key(entry)
        val media = item(entry)
        val history = stats(entry)
        SortRow(entry, id, keys.map { it.field.text?.let { field -> sortText(field, media) } },
            keys.map { sortNumber(it.field, media, history, now) })
    }
    val comparator = keys.mapIndexed { index, (field, direction) ->
        if (field.text != null) smartOrder<SortRow<T>, String>(direction) { it.text[index] }
        else smartOrder<SortRow<T>, Long>(direction) { it.numbers[index] }
    }.reduce { first, then -> first.then(then) }
    return indexed.sortedWith(comparator.thenBy { it.id }).map { it.entry }
}

private data class SortRow<T>(val entry: T, val id: String, val text: List<String?>, val numbers: List<Long?>)

private fun <T, C : Comparable<C>> smartOrder(direction: SmartDirection, value: (T) -> C?): Comparator<T> =
    Comparator { left, right ->
        val a = value(left)
        val b = value(right)
        when {
            a == null -> if (b == null) 0 else 1
            b == null -> -1
            direction == SmartDirection.Descending -> b.compareTo(a)
            else -> a.compareTo(b)
        }
    }

private fun sortText(field: TextField, item: FilterItem): String? =
    if (field == TextField.Words) item.text[TextField.Title] ?: item.text[TextField.EpisodeTitle]
    else item.text[field] ?: item.contextText?.get(field)

private fun sortNumber(field: SmartField, item: FilterItem, stats: FilterStats, now: Long): Long? = when (field) {
    SmartField.Type -> item.kind?.ordinal?.toLong()
    SmartField.Status -> item.status?.ordinal?.toLong()
    SmartField.Unplayed -> if (item.kind == MediaKind.Music) (stats.plays == 0L).bit() else
        (item.status == ListeningStatus.NotStarted).bit()
    SmartField.Finished -> (item.status == ListeningStatus.Finished).bit()
    SmartField.Downloaded -> item.isDownloaded().bit()
    SmartField.Chapters -> item.hasChapters.bit()
    SmartField.Explicit -> item.explicit.bit()
    SmartField.Rated -> (stats.rated || stats.rating != 0L).bit()
    else -> field.number?.let { filterNumber(it, item, stats, now) }
}

private fun Boolean.bit() = if (this) 1L else 0L

private fun stableRank(seed: Long, key: String): Long {
    var hash = seed xor 0x517cc1b727220a95L
    for (char in key) hash = (hash xor char.code.toLong()) * 1099511628211L
    hash = (hash xor (hash ushr 30)) * -4658895280553007687L
    hash = (hash xor (hash ushr 27)) * -7723592293110705685L
    return hash xor (hash ushr 31)
}

internal fun <T> evaluatePlaylistMemberships(
    playlists: List<Playlist>, entries: List<T>, now: Long,
    key: (T) -> String, item: (T) -> FilterItem, stats: (T) -> FilterStats,
    requested: Long? = null, checkActive: () -> Unit = {},
): Map<Long, List<T>> {
    val definitions = playlists.associateBy { it.id }
    val resolved = mutableMapOf<Long, List<T>>()
    val memberships = mutableMapOf<Long, Set<String>>()
    val path = linkedSetOf<Long>()
    val cycles = mutableSetOf<Long>()
    fun resolve(id: Long): Set<String>? {
        checkActive()
        if (id in cycles) return null
        memberships[id]?.let { return it }
        val definition = definitions[id] ?: return null
        val smart = definition.smart
        if (smart == null) return definition.trackIds.mapTo(hashSetOf()) { id ->
            val owner = spokenPlaylistRef(id)?.owner
            if (owner?.kind == MediaKind.Book) "book:${owner.id}" else id
        }.also { memberships[id] = it }
        if (!path.add(id)) {
            cycles.addAll(path.dropWhile { it != id })
            return null
        }
        val dependencies = smart.ruleSet.membershipIds().associateWith(::resolve)
        path.remove(id)
        if (id in cycles || smart.hasUnknownRules) return null
        val result = evaluateSmartPlaylist(smart, entries, now, key, item, stats,
            membership = { target, key -> dependencies[target]?.contains(key) },
            checkActive = checkActive)
        resolved[id] = result
        return result.mapTo(hashSetOf(), key).also { memberships[id] = it }
    }
    val requestedIds = if (requested == null) playlists.filter { it.smart != null }.map { it.id } else listOf(requested)
    return requestedIds.associateWith {
        resolve(it)
        resolved[it].orEmpty()
    }
}

private fun FilterRuleSet.membershipIds(): Set<Long> = buildSet {
    for (rule in rules) when (rule) {
        is FilterRule.Membership -> add(rule.playlistId)
        is FilterRule.Group -> addAll(rule.rules.membershipIds())
        else -> Unit
    }
}
