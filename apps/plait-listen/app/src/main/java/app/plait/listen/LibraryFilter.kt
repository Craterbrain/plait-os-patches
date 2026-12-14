package app.plait.listen

import java.text.Normalizer
import java.util.Locale
import java.time.Instant
import java.time.ZoneId

internal enum class MediaKind { Music, Book, Podcast }
internal enum class ListeningStatus { NotStarted, InProgress, Finished }
internal enum class TextField { Words, Title, Artist, Album, AlbumArtist, Genre, Author, Narrator, Show, EpisodeTitle, Composer, Format, Folder, Source, Series }
internal enum class NumberField { Year, AddedAge, Played, Skipped, Duration, Rating, LastPlayedAge, TrackNumber, DiscNumber, ReleaseDate, Bitrate, SampleRate, FileSize, Modified, LastSkipped, RecentPlays, Season, EpisodeNumber, Published, Progress }
internal enum class TextOperator { Is, IsNot, Contains, StartsWith, DoesNotContain, EndsWith, IsEmpty, IsSet }
internal enum class NumberOperator { Equal, Greater, GreaterOrEqual, Less, LessOrEqual, Between, InLast, NotBetween, NotInLast, Before, After, IsEmpty, IsSet }
internal enum class FilterFlag { Unplayed, Finished, Downloaded, Explicit, Rated, HasChapters }
internal enum class AgeUnit(val token: String, val singular: String, val plural: String) {
    Days("d", "day", "days"), Weeks("w", "week", "weeks"),
    Months("mo", "month", "months"), Years("y", "year", "years");
    fun label(amount: Long) = if (amount == 1L) singular else plural
}

internal data class DatePeriod(val amount: Long, val unit: AgeUnit) : java.io.Serializable {
    fun cutoff(now: Long, zone: ZoneId): Long {
        val date = Instant.ofEpochMilli(now).atZone(zone)
        val boundary = when (unit) {
            AgeUnit.Days -> date.minusDays(amount)
            AgeUnit.Weeks -> date.minusWeeks(amount)
            AgeUnit.Months -> date.minusMonths(amount)
            AgeUnit.Years -> date.minusYears(amount)
        }
        return boundary.toInstant().toEpochMilli()
    }
}

internal enum class RuleDurationUnit(val millis: Long, val singular: String, val plural: String) {
    Minutes(60_000, "minute", "minutes"), Hours(3_600_000, "hour", "hours")
}

internal enum class RuleMatch { All, Any }

/** Shared by text search, quick filters, and the smart-playlist rule editor. Times are milliseconds. */
internal sealed interface FilterRule : java.io.Serializable {
    data class Text(val field: TextField, val operator: TextOperator, val value: String) : FilterRule
    data class Number(
        val field: NumberField,
        val operator: NumberOperator,
        val value: Long,
        val end: Long = value,
        val window: Long = 30 * DAY_MILLIS,
        val calendarRange: Boolean = false,
        val period: DatePeriod? = null,
        val durationUnit: RuleDurationUnit? = null,
    ) : FilterRule
    data class Group(val rules: FilterRuleSet) : FilterRule
    data class Membership(val playlistId: Long, val included: Boolean = true) : FilterRule
    data class Type(val kinds: Set<MediaKind>) : FilterRule
    data class Flag(val flag: FilterFlag, val value: Boolean = true) : FilterRule
    data class Status(val status: ListeningStatus) : FilterRule
}

internal data class FilterRuleSet(val rules: List<FilterRule>, val match: RuleMatch = RuleMatch.All) : java.io.Serializable

internal data class FilterStats(
    val plays: Long = 0,
    val skips: Long = 0,
    val rating: Long = 0,
    val added: Long? = null,
    val lastPlayed: Long? = null,
    val lastSkipped: Long? = null,
    val rated: Boolean = false,
    val playEvents: List<Long> = emptyList(),
)

private val diacritics = Regex("\\p{M}+")
private val whitespace = Regex("[\\p{Z}\\s]+")

internal fun normalizeSearch(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(diacritics, "")
        .lowercase(Locale.ROOT).uppercase(Locale.ROOT).lowercase(Locale.ROOT)
        .replace(whitespace, " ").trim()

/** Immutable normalized fields. Reuse when history, a bookmark, or download state changes. */
internal class FilterText(fields: Map<TextField, String?>) {
    private val labels = fields.mapNotNull { (key, value) -> value?.trim()?.takeIf(String::isNotEmpty)?.let { key to it } }.toMap()
    private val values = fields.mapNotNull { (field, raw) ->
        raw?.let(::normalizeSearch)?.takeIf(String::isNotEmpty)?.let { field to it }
    }.toMap()

    operator fun get(field: TextField): String? = values[field]
    fun label(field: TextField): String? = labels[field]
    fun any(test: (String) -> Boolean) = values.values.any(test)
}

internal data class FilterItem(
    val text: FilterText,
    val kind: MediaKind? = null,
    val year: Long? = null,
    val added: Long? = null,
    val duration: Long? = null,
    val status: ListeningStatus? = null,
    val downloaded: Boolean = kind != MediaKind.Podcast,
    val explicit: Boolean = false,
    val contextText: FilterText? = null,
    val numbers: Map<NumberField, Long> = emptyMap(),
    val albumKey: String? = null,
    val hasChapters: Boolean = false,
    val sources: List<String> = emptyList(),
)

internal fun filterNumber(field: NumberField, item: FilterItem, stats: FilterStats, now: Long, window: Long = 30 * DAY_MILLIS): Long? =
    when (field) {
        NumberField.Year -> item.year
        NumberField.AddedAge -> stats.added ?: item.added
        NumberField.LastPlayedAge -> stats.lastPlayed
        NumberField.LastSkipped -> stats.lastSkipped
        NumberField.Played -> stats.plays.takeIf { item.kind == MediaKind.Music }
        NumberField.Skipped -> stats.skips.takeIf { item.kind == MediaKind.Music }
        NumberField.Rating -> stats.rating.takeIf { stats.rated || stats.rating != 0L }
        NumberField.Duration -> item.duration
        NumberField.RecentPlays -> if (item.kind == MediaKind.Music) stats.playEvents.count { it in (now - window)..now }.toLong() else null
        else -> item.numbers[field]
    }

internal val NumberField.isDate get() = this in dateFields
private val dateFields = setOf(NumberField.AddedAge, NumberField.LastPlayedAge, NumberField.LastSkipped,
    NumberField.Modified, NumberField.ReleaseDate, NumberField.Published)

internal fun FilterItem.isDownloaded() = when (kind) {
    MediaKind.Music, MediaKind.Book, MediaKind.Podcast -> downloaded
    null -> false
}

internal class PreparedFilter(ruleSet: FilterRuleSet, now: Long, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val predicates = ruleSet.rules.map { prepare(it, now) }
    private val matchAll = ruleSet.match == RuleMatch.All

    fun matches(
        item: FilterItem, stats: FilterStats = EMPTY_STATS, contextTitle: String? = null,
        membership: (Long) -> Boolean? = { null },
    ): Boolean {
        if (predicates.isEmpty()) return true
        return if (matchAll) predicates.all { it(item, stats, contextTitle, membership) }
        else predicates.any { it(item, stats, contextTitle, membership) }
    }

    private fun prepare(rule: FilterRule, now: Long): (FilterItem, FilterStats, String?, (Long) -> Boolean?) -> Boolean = when (rule) {
        is FilterRule.Group -> {
            val group = PreparedFilter(rule.rules, now, zone)
            ({ item, stats, title, membership -> group.matches(item, stats, title, membership) })
        }
        is FilterRule.Membership -> { _, _, _, membership -> membership(rule.playlistId) == rule.included }
        is FilterRule.Text -> {
            val needle = normalizeSearch(rule.value)
            val test: (String) -> Boolean = when (rule.operator) {
                TextOperator.Is, TextOperator.IsNot -> { value -> value == needle }
                TextOperator.Contains, TextOperator.DoesNotContain -> { value -> value.contains(needle) }
                TextOperator.StartsWith -> { value -> value.startsWith(needle) }
                TextOperator.EndsWith -> { value -> value.endsWith(needle) }
                TextOperator.IsEmpty, TextOperator.IsSet -> { _ -> true }
            }
            val invert = rule.operator in setOf(TextOperator.IsNot, TextOperator.DoesNotContain, TextOperator.IsEmpty)
            val checkPresence = rule.operator == TextOperator.IsEmpty || rule.operator == TextOperator.IsSet
            ({ item, _, contextTitle, _ ->
                val found = if (rule.field == TextField.Words) {
                    contextTitle?.let(test) == true || item.text.any(test) || item.contextText?.any(test) == true
                } else if (rule.field == TextField.Source && item.sources.isNotEmpty()) {
                    item.sources.any { test(normalizeSearch(it)) }
                } else {
                    item.text[rule.field]?.let(test) == true || item.contextText?.get(rule.field)?.let(test) == true
                }
                (checkPresence || needle.isNotEmpty()) && found != invert
            })
        }
        is FilterRule.Number -> {
            val cutoff = rule.period?.let { runCatching { it.cutoff(now, zone) }.getOrNull() }
            ({ item, stats, _, _ ->
                val raw = filterNumber(rule.field, item, stats, now, rule.window)
                    ?: stats.rating.takeIf { rule.field == NumberField.Rating && item.kind == MediaKind.Music &&
                        rule.operator != NumberOperator.IsEmpty && rule.operator != NumberOperator.IsSet }
                val relative = when (rule.operator) {
                    NumberOperator.Before, NumberOperator.After, NumberOperator.IsSet, NumberOperator.IsEmpty, NumberOperator.NotBetween -> false
                    NumberOperator.Between -> rule.field.isDate && !rule.calendarRange
                    else -> rule.field.isDate
                }
                val value = if (relative) age(now, raw) else raw
                when {
                    rule.period != null -> raw != null && cutoff != null && raw <= now &&
                        if (rule.operator == NumberOperator.NotInLast) raw < cutoff else raw > cutoff
                    rule.operator == NumberOperator.IsEmpty -> value == null
                    rule.operator == NumberOperator.IsSet -> value != null
                    value == null -> false
                    else -> when (rule.operator) {
                        NumberOperator.Equal -> value == rule.value
                        NumberOperator.Greater -> value > rule.value
                        NumberOperator.After -> dayStart(value) > rule.value
                        NumberOperator.GreaterOrEqual -> value >= rule.value
                        NumberOperator.Less, NumberOperator.InLast -> value < rule.value
                        NumberOperator.Before -> dayStart(value) < rule.value
                        NumberOperator.LessOrEqual -> value <= rule.value
                        NumberOperator.Between -> (if (rule.calendarRange) dayStart(value) else value) in rule.value..rule.end
                        NumberOperator.NotBetween -> (if (rule.field.isDate) dayStart(value) else value) !in rule.value..rule.end
                        NumberOperator.NotInLast -> value >= rule.value
                        NumberOperator.IsEmpty, NumberOperator.IsSet -> error("Handled above")
                    }
                }
            })
        }
        is FilterRule.Type -> { item, _, _, _ -> item.kind in rule.kinds }
        is FilterRule.Status -> { item, _, _, _ -> item.status == rule.status }
        is FilterRule.Flag -> { item, stats, _, _ ->
            val found = when (rule.flag) {
                FilterFlag.Unplayed -> when (item.kind) {
                    MediaKind.Music -> stats.plays == 0L
                    MediaKind.Book, MediaKind.Podcast -> item.status == ListeningStatus.NotStarted
                    null -> !rule.value
                }
                FilterFlag.Finished -> item.status == ListeningStatus.Finished
                FilterFlag.Downloaded -> if (item.kind == null) !rule.value else item.isDownloaded()
                FilterFlag.HasChapters -> item.hasChapters
                FilterFlag.Explicit -> item.explicit
                FilterFlag.Rated -> stats.rated || stats.rating != 0L
            }
            found == rule.value
        }
    }

    private fun age(now: Long, date: Long?) = date?.takeIf { it <= now }?.let { now - it }
}

internal val EMPTY_STATS = FilterStats()
internal const val DAY_MILLIS = 86_400_000L

internal data class FilterToken(val label: String, val start: Int, val end: Int, val rule: FilterRule) {
    fun removeFrom(input: String): String {
        if (start < 0 || end > input.length || start > end || input.substring(start, end) != label) return input
        if (start > 0 && !input[start - 1].isWhitespace() || end < input.length && !input[end].isWhitespace()) return input
        val before = input.substring(0, start).trimEnd()
        val after = input.substring(end).trimStart()
        return if (before.isEmpty() || after.isEmpty()) before + after else "$before $after"
    }
}

internal data class ParsedFilter(val tokens: List<FilterToken>, val words: List<String>) {
    val wordRules = words.map { FilterRule.Text(TextField.Words, TextOperator.Contains, it) }
    val rules = wordRules + tokens.map { it.rule }
}

internal fun parseFilter(query: String): ParsedFilter {
    val input = query.take(8192)
    val tokens = mutableListOf<FilterToken>()
    val words = mutableListOf<String>()
    var cursor = 0
    var quotesExhausted = false
    while (cursor < input.length) {
        if (input[cursor].isWhitespace()) {
            cursor++
            continue
        }
        val start = cursor
        val decoded = StringBuilder()
        var validQuotes = true
        while (cursor < input.length && !input[cursor].isWhitespace()) {
            val char = input[cursor++]
            if (char != '"') {
                decoded.append(char)
                continue
            }
            val endQuote = if (quotesExhausted) -1 else closingQuote(input, cursor)
            if (endQuote == -1) {
                quotesExhausted = true
                decoded.append(char)
                validQuotes = false
                continue
            }
            while (cursor < endQuote) {
                if (input[cursor] == '\\' && cursor + 1 < endQuote && (input[cursor + 1] == '"' || input[cursor + 1] == '\\')) {
                    cursor++
                }
                decoded.append(input[cursor++])
            }
            cursor = endQuote + 1
        }
        val raw = input.substring(start, cursor)
        val text = decoded.toString()
        val rule = if (validQuotes && !raw.startsWith('"')) tokenRule(text) else null
        if (rule != null) tokens += FilterToken(raw, start, cursor, rule)
        else words += normalizeSearch(if (validQuotes) text else raw).split(' ').filter(String::isNotEmpty)
    }
    return ParsedFilter(tokens, words)
}

private fun closingQuote(input: String, start: Int): Int {
    var escaped = false
    for (index in start until input.length) {
        val char = input[index]
        if (char == '"' && !escaped) return index
        escaped = char == '\\' && !escaped
    }
    return -1
}

private fun tokenRule(token: String): FilterRule? {
    val lower = token.lowercase(Locale.ROOT)
    val negated = lower.startsWith('-') || lower.startsWith("not:")
    val flagKey = lower.removePrefix("-").removePrefix("not:")
    val flag = when (flagKey) {
        "unplayed", "played" -> FilterFlag.Unplayed
        "finished" -> FilterFlag.Finished
        "downloaded" -> FilterFlag.Downloaded
        "explicit" -> FilterFlag.Explicit
        "rated" -> FilterFlag.Rated
        "chapters", "haschapters", "has-chapters" -> FilterFlag.HasChapters
        else -> null
    }
    if (flag != null) return FilterRule.Flag(flag, !negated xor (flagKey == "played"))
    val key = lower.substringBefore(':')
    if (':' !in token) return null
    val value = token.substringAfter(':').trim()
    if (value.isEmpty()) return null
    return when (key) {
        "source" -> FilterRule.Text(TextField.Source, TextOperator.Contains, value)
        "series" -> FilterRule.Text(TextField.Series, TextOperator.Contains, value)
        "artist" -> FilterRule.Text(TextField.Artist, TextOperator.Contains, value)
        "album" -> FilterRule.Text(TextField.Album, TextOperator.Contains, value)
        "genre" -> FilterRule.Text(TextField.Genre, TextOperator.Contains, value)
        "year" -> numberRule(NumberField.Year, value)
        "added" -> dateToken(NumberField.AddedAge, value) ?: numberRule(NumberField.AddedAge, value)
        "lastplayed" -> dateToken(NumberField.LastPlayedAge, value)
        "lastskipped" -> dateToken(NumberField.LastSkipped, value)
        "published" -> dateToken(NumberField.Published, value)
        "released" -> dateToken(NumberField.ReleaseDate, value)
        "modified" -> dateToken(NumberField.Modified, value)
        "played" -> dateToken(NumberField.LastPlayedAge, value, allowLiteral = false) ?: numberRule(NumberField.Played, value)
        "skipped" -> numberRule(NumberField.Skipped, value)
        "duration" -> numberRule(NumberField.Duration, value)
        "rating" -> numberRule(NumberField.Rating, value)
        "type" -> {
            val kinds = value.split('|').map { name ->
                MediaKind.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: return null
            }
            FilterRule.Type(kinds.toSet())
        }
        else -> null
    }
}

private val comparison = Regex("^(>=|<=|>|<|=)?([^.=<>]+)(?:\\.\\.([^.=<>]+))?$")
private val interval = Regex("^(\\d+)(ms|[smhd])?$", RegexOption.IGNORE_CASE)

private val ageToken = Regex("([<>]?)([0-9]+)(d|w|mo|y)", RegexOption.IGNORE_CASE)

private fun dateToken(field: NumberField, value: String, allowLiteral: Boolean = true): FilterRule.Number? {
    ageToken.matchEntire(value)?.destructured?.let { (op, amount, suffix) ->
        val count = amount.toLongOrNull()?.takeIf { it in 1..999_999 } ?: return null
        val unit = AgeUnit.entries.first { it.token.equals(suffix, true) }
        return FilterRule.Number(field, if (op == ">") NumberOperator.NotInLast else NumberOperator.InLast,
            count, period = DatePeriod(count, unit))
    }
    if (!allowLiteral || value.firstOrNull() !in listOf('<', '>')) return null
    val date = calendarDate(value.drop(1)) ?: return null
    return FilterRule.Number(field, if (value.startsWith('<')) NumberOperator.Before else NumberOperator.After, date)
}

private fun numberRule(field: NumberField, input: String): FilterRule.Number? {
    val match = comparison.matchEntire(input) ?: return null
    val (comparison, start, end) = match.destructured
    val value = numberValue(field, start) ?: return null
    if (end.isNotEmpty()) {
        if (comparison.isNotEmpty()) return null
        val upper = numberValue(field, end)?.takeIf { it >= value } ?: return null
        return FilterRule.Number(field, NumberOperator.Between, value, upper)
    }
    val operator = when (comparison) {
        ">" -> NumberOperator.Greater
        ">=" -> NumberOperator.GreaterOrEqual
        "<" -> if (field == NumberField.AddedAge) NumberOperator.InLast else NumberOperator.Less
        "<=" -> NumberOperator.LessOrEqual
        else -> if (comparison.isEmpty() && field == NumberField.AddedAge) NumberOperator.InLast else NumberOperator.Equal
    }
    return FilterRule.Number(field, operator, value)
}

internal fun numberValue(field: NumberField, input: String): Long? {
    if (field == NumberField.Duration || field.isDate) {
        val (digits, suffix) = (interval.matchEntire(input.trim()) ?: return null).destructured
        val amount = digits.toLongOrNull() ?: return null
        val multiplier = when (suffix.lowercase(Locale.ROOT)) {
            "ms" -> 1L
            "m" -> 60_000L
            "h" -> 3_600_000L
            "d" -> DAY_MILLIS
            "s" -> 1_000L
            else -> if (field != NumberField.Duration) DAY_MILLIS else 1_000L
        }
        return amount.takeIf { it <= Long.MAX_VALUE / multiplier }?.times(multiplier)
    }
    val value = input.trim().toLongOrNull()?.takeIf { it >= 0 } ?: return null
    return when (field) {
        NumberField.Year -> value.takeIf { it in 1..9999 }
        NumberField.Rating -> value.takeIf { it <= 5 }
        NumberField.Progress -> value.takeIf { it <= 100 }
        else -> value
    }
}

private fun dayStart(value: Long) = Math.floorDiv(value, DAY_MILLIS) * DAY_MILLIS

internal fun calendarDate(value: String): Long? = try {
    java.time.LocalDate.parse(value.trim()).toEpochDay() * DAY_MILLIS
} catch (_: java.time.format.DateTimeParseException) {
    null
}

internal fun releaseDateMillis(metadata: TrackMetadata): Long? =
    metadata.releaseDate?.take(10)?.let(::calendarDate)
        ?: metadata.year?.let { java.time.LocalDate.of(it, 1, 1).toEpochDay() * DAY_MILLIS }

internal fun audioFormat(name: String?, mime: String?): String? {
    val extension = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
    return when (extension) {
        "mp3", "flac", "opus", "ogg", "wav", "aiff", "alac", "ac3", "amr" -> extension.uppercase(Locale.ROOT)
        "aac", "m4a", "m4b" -> "AAC"
        "oga" -> "OGG"
        else -> when (mime) {
            "audio/mpeg" -> "MP3"
            "audio/aac", "audio/mp4" -> "AAC"
            "audio/flac", "audio/x-flac" -> "FLAC"
            "audio/opus" -> "Opus"
            "audio/ogg", "application/ogg" -> "OGG"
            else -> null
        }
    }
}
