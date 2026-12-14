package app.plait.listen

import java.time.Instant
import java.time.ZoneId

internal val ALL_MEDIA_KINDS = MediaKind.entries.toSet()

internal fun possibleKinds(rules: FilterRuleSet): Set<MediaKind> {
    if (rules.rules.isEmpty()) return ALL_MEDIA_KINDS
    val allowed = rules.rules.map {
        when (it) {
            is FilterRule.Type -> it.kinds
            is FilterRule.Group -> possibleKinds(it.rules)
            is FilterRule.Flag -> when {
                it.flag == FilterFlag.Downloaded && !it.value -> setOf(MediaKind.Podcast)
                it.flag == FilterFlag.Finished && it.value -> setOf(MediaKind.Book, MediaKind.Podcast)
                it.flag == FilterFlag.HasChapters && it.value -> setOf(MediaKind.Book, MediaKind.Podcast)
                else -> ALL_MEDIA_KINDS
            }
            else -> ALL_MEDIA_KINDS
        }
    }
    return if (rules.match == RuleMatch.All) allowed.reduce { a, b -> a intersect b } else allowed.flatten().toSet()
}

internal enum class RuleCategory(val label: String, val description: String) {
    Availability("Availability", "Type and offline availability"),
    Listening("Listening", "Play counts, progress and playback status"),
    Dates("Dates", "When items were added, released or played"),
    Ratings("Ratings", "Stars and whether an item has a rating"),
    SongInfo("Song info", "Titles, artists, albums and other tags"),
    File("File", "Duration, format, folder and file properties"),
    Podcasts("Podcasts", "Shows, episodes and chapter markers"),
    Books("Books", "Authors, narrators and reading progress"),
    Playlists("Playlists", "Membership in another playlist"),
}

internal val SmartField.category get() = when (this) {
    SmartField.Type, SmartField.Downloaded -> RuleCategory.Availability
    SmartField.Played, SmartField.Skipped, SmartField.Status, SmartField.Unplayed,
    SmartField.Finished, SmartField.RecentPlays -> RuleCategory.Listening
    SmartField.Added, SmartField.LastPlayed, SmartField.Year, SmartField.ReleaseDate,
    SmartField.LastSkipped, SmartField.Published, SmartField.Modified -> RuleCategory.Dates
    SmartField.Rating, SmartField.Rated -> RuleCategory.Ratings
    SmartField.Duration, SmartField.Format, SmartField.Folder, SmartField.FileSize,
    SmartField.Bitrate, SmartField.SampleRate -> RuleCategory.File
    SmartField.Show, SmartField.EpisodeTitle, SmartField.Season, SmartField.EpisodeNumber, SmartField.Chapters -> RuleCategory.Podcasts
    SmartField.Author, SmartField.Narrator, SmartField.Progress -> RuleCategory.Books
    SmartField.Membership -> RuleCategory.Playlists
    else -> RuleCategory.SongInfo
}

internal val SmartField.description get() = when (this) {
    SmartField.Added -> "When the item was added to the library"
    SmartField.LastPlayed -> "When a play was last recorded"
    SmartField.LastSkipped -> "When a song was last skipped"
    SmartField.Downloaded -> "Available offline, including linked local files"
    SmartField.Duration -> "How long an item runs"
    SmartField.Rating -> "The star rating you gave a song"
    SmartField.Rated -> "Whether a song has a star rating"
    SmartField.Played -> "Total times a song was played"
    SmartField.RecentPlays -> "Times a song was played within a period"
    SmartField.Unplayed -> "Whether you have played the item"
    SmartField.Show -> "Name of the podcast show"
    SmartField.EpisodeTitle -> "Title of a podcast episode"
    SmartField.Author -> "Who wrote the book"
    SmartField.Composer -> "Who wrote the music"
    SmartField.Chapters -> "Whether a book or episode has chapter markers"
    SmartField.Progress -> "Percentage of the book already played"
    SmartField.Membership -> "Whether an item belongs to another playlist"
    SmartField.Published -> "When a podcast episode was published"
    SmartField.ReleaseDate -> "When the song or book was released"
    SmartField.Format -> "File type such as MP3, FLAC or Opus"
    SmartField.Folder -> "Where the file is stored"
    SmartField.Source -> "This device or the Audiobookshelf server"
    SmartField.Series -> "The book series"
    SmartField.Words -> "Words anywhere in the item’s tags"
    SmartField.Title -> "The name of the song, book or episode"
    SmartField.Artist -> "Who performed the song"
    SmartField.Album -> "Name of the album containing the item"
    SmartField.AlbumArtist -> "The artist credited for the whole album"
    SmartField.Genre -> "The genre assigned in the item’s tags"
    SmartField.Narrator -> "Who reads the audiobook"
    SmartField.EpisodeTitle -> "The episode’s name within a show"
    SmartField.Year -> "The year in the item’s tags"
    SmartField.Skipped -> "Total times a song was skipped"
    SmartField.Type -> "Songs, books or podcast episodes"
    SmartField.Status -> "Whether you started or finished listening"
    SmartField.Finished -> "Whether you finished listening"
    SmartField.Explicit -> "Whether the item is marked explicit"
    SmartField.TrackNumber -> "Where the song appears on the disc"
    SmartField.DiscNumber -> "Which disc contains the song"
    SmartField.Bitrate -> "Encoded audio bits per second"
    SmartField.SampleRate -> "Audio samples per second"
    SmartField.FileSize -> "How many bytes the local file uses"
    SmartField.Modified -> "When the file was last changed"
    SmartField.Season -> "The podcast’s season number"
    SmartField.EpisodeNumber -> "The number assigned to the episode"
}

private val SmartField.synonyms get() = when (this) {
    SmartField.Added -> "new recent latest imported age"
    SmartField.Downloaded -> "offline saved local streaming available"
    SmartField.Rating -> "stars favourite favorite scored"
    SmartField.Duration -> "length long short time runtime"
    SmartField.Show -> "podcast show series"
    SmartField.Author, SmartField.Composer -> "author writer written by"
    SmartField.Unplayed -> "never played heard listened"
    SmartField.LastPlayed -> "recently listened age"
    SmartField.Chapters -> "markers sections"
    SmartField.Format -> "extension codec"
    else -> ""
}

internal val SmartField.kinds get() = when (this) {
    SmartField.Show, SmartField.EpisodeTitle, SmartField.Published, SmartField.Season, SmartField.EpisodeNumber -> setOf(MediaKind.Podcast)
    SmartField.Narrator, SmartField.Progress -> setOf(MediaKind.Book)
    SmartField.Author -> setOf(MediaKind.Book, MediaKind.Podcast)
    SmartField.Chapters, SmartField.Finished, SmartField.Status -> setOf(MediaKind.Book, MediaKind.Podcast)
    SmartField.Album, SmartField.AlbumArtist, SmartField.Genre, SmartField.Year, SmartField.ReleaseDate, SmartField.LastPlayed ->
        setOf(MediaKind.Music, MediaKind.Book)
    SmartField.Artist, SmartField.Played, SmartField.Skipped, SmartField.RecentPlays, SmartField.Rating,
    SmartField.Rated, SmartField.Composer, SmartField.TrackNumber, SmartField.DiscNumber, SmartField.Format,
    SmartField.Folder, SmartField.Bitrate, SmartField.SampleRate, SmartField.Modified, SmartField.LastSkipped, SmartField.Added ->
        setOf(MediaKind.Music)
    SmartField.FileSize -> setOf(MediaKind.Music, MediaKind.Book)
    else -> ALL_MEDIA_KINDS
}

private fun searchTerms(query: String) = normalizeSearch(query).split(' ').filter(String::isNotBlank)
private fun matchesTerms(terms: List<String>, text: String) = normalizeSearch(text).let { text -> terms.all { it in text } }

internal fun matchingRuleFields(query: String, kinds: Set<MediaKind>, showAll: Boolean): List<SmartField> {
    val terms = searchTerms(query)
    return SmartField.entries.filter { field ->
        (showAll || field.kinds.any { it in kinds }) &&
            matchesTerms(terms, "${field.label} ${field.description} ${field.synonyms}")
    }
}

internal data class SuggestedRule(val label: String, val rule: FilterRule)

internal fun relativeRule(field: NumberField, amount: Long, unit: AgeUnit, newer: Boolean = true) =
    FilterRule.Number(field, if (newer) NumberOperator.InLast else NumberOperator.NotInLast,
        amount, period = DatePeriod(amount, unit))

private val rulePresets = listOf(
    SuggestedRule("Downloaded", FilterRule.Flag(FilterFlag.Downloaded)),
    SuggestedRule("Not downloaded (streaming only)", FilterRule.Flag(FilterFlag.Downloaded, false)),
    SuggestedRule("Added in the last week", relativeRule(NumberField.AddedAge, 1, AgeUnit.Weeks)),
    SuggestedRule("Added in the last month", relativeRule(NumberField.AddedAge, 1, AgeUnit.Months)),
    SuggestedRule("Added more than a year ago", relativeRule(NumberField.AddedAge, 1, AgeUnit.Years, newer = false)),
    SuggestedRule("Played in the last month", relativeRule(NumberField.LastPlayedAge, 1, AgeUnit.Months)),
    SuggestedRule("Not played in 6 months", FilterRule.Group(FilterRuleSet(listOf(
        relativeRule(NumberField.LastPlayedAge, 6, AgeUnit.Months, newer = false), FilterRule.Flag(FilterFlag.Unplayed),
    ), RuleMatch.Any))),
    SuggestedRule("Never played", FilterRule.Flag(FilterFlag.Unplayed)),
    SuggestedRule("Rated 4 stars or more", FilterRule.Number(NumberField.Rating, NumberOperator.GreaterOrEqual, 4)),
    SuggestedRule("Longer than an hour", FilterRule.Number(NumberField.Duration, NumberOperator.Greater,
        3_600_000, durationUnit = RuleDurationUnit.Hours)),
    SuggestedRule("Shorter than 5 minutes", FilterRule.Number(NumberField.Duration, NumberOperator.Less,
        300_000, durationUnit = RuleDurationUnit.Minutes)),
    SuggestedRule("Released before 2000", FilterRule.Number(NumberField.ReleaseDate, NumberOperator.Before,
        requireNotNull(calendarDate("2000-01-01")))),
    SuggestedRule("In progress", FilterRule.Status(ListeningStatus.InProgress)),
    SuggestedRule("New episodes", FilterRule.Group(FilterRuleSet(listOf(
        FilterRule.Type(setOf(MediaKind.Podcast)), FilterRule.Status(ListeningStatus.NotStarted),
    )))),
    SuggestedRule("Has chapters", FilterRule.Flag(FilterFlag.HasChapters)),
)

internal fun matchingSuggestedRules(query: String, kinds: Set<MediaKind>, showAll: Boolean): List<SuggestedRule> {
    val terms = searchTerms(query)
    return rulePresets.filter { suggestion ->
        val field = SmartRuleDraft.from(suggestion.rule).takeIf { it.group == null }?.field
        val possible = possibleKinds(FilterRuleSet(listOf(suggestion.rule))).intersect(field?.kinds ?: ALL_MEDIA_KINDS)
        (showAll || possible.any { it in kinds }) &&
            matchesTerms(terms, "${suggestion.label} ${field?.synonyms.orEmpty()}")
    }
}

internal data class SuggestionItem(val item: FilterItem, val stats: FilterStats = EMPTY_STATS)
internal data class SmartSuggestion(val name: String, val rules: FilterRuleSet, val sort: SmartSort)

internal fun smartSuggestions(entries: List<SuggestionItem>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<SmartSuggestion> {
    fun type(kind: MediaKind) = FilterRule.Type(setOf(kind))
    val unplayed = FilterRule.Flag(FilterFlag.Unplayed)
    val podcast = type(MediaKind.Podcast)
    val music = type(MediaKind.Music)
    val book = type(MediaKind.Book)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val monthStart = today.withDayOfMonth(1).toEpochDay() * DAY_MILLIS
    val newest = SmartSort(SmartField.Added, SmartDirection.Descending)
    val published = SmartSort(SmartField.Published, SmartDirection.Descending)
    fun suggestion(name: String, sort: SmartSort, vararg rules: FilterRule) = SmartSuggestion(name, FilterRuleSet(rules.toList()), sort)
    val topGenre = entries.filter { it.item.kind == MediaKind.Music }.mapNotNull { it.item.text[TextField.Genre]?.let { key -> key to it } }
        .groupBy({ it.first }, { it.second }).maxByOrNull { it.value.size }?.value?.firstOrNull()?.item?.text?.label(TextField.Genre)
    return listOfNotNull(
        suggestion("Downloaded episodes you haven’t played", published, podcast, FilterRule.Flag(FilterFlag.Downloaded), unplayed),
        suggestion("Songs added this month", newest, music, FilterRule.Number(NumberField.AddedAge, NumberOperator.Between,
            monthStart, today.toEpochDay() * DAY_MILLIS, calendarRange = true)),
        topGenre?.let { suggestion("Unplayed from your top genre ($it)", SmartSort(), music, unplayed,
            FilterRule.Text(TextField.Genre, TextOperator.Is, it)) },
        suggestion("Books you started but haven’t finished", SmartSort(), book, FilterRule.Status(ListeningStatus.InProgress)),
        suggestion("Episodes older than a month, not played", published, podcast, unplayed,
            relativeRule(NumberField.Published, 1, AgeUnit.Months, newer = false)),
    ).filter { suggestion ->
        val filter = PreparedFilter(suggestion.rules, now, zone)
        entries.any { filter.matches(it.item, it.stats) }
    }
}

internal val libraryValueFields = setOf(TextField.Genre, TextField.Artist, TextField.Album, TextField.Show,
    TextField.Author, TextField.Format, TextField.Folder)

internal fun ruleLibraryValues(items: List<FilterItem>): Map<TextField, List<String>> =
    libraryValueFields.associateWith { field ->
        items.asSequence().mapNotNull { it.text.label(field) ?: it.contextText?.label(field) }
            .distinctBy(::normalizeSearch).sortedWith(String.CASE_INSENSITIVE_ORDER).toList()
    }
