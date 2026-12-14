package app.plait.listen

import org.junit.Assert.*
import org.junit.Test

class RichSmartPlaylistTest {
    private val today = calendarDate("2026-12-07")!!
    private val yesterday = today - DAY_MILLIS
    private val blank = SmartPlaylist(FilterRuleSet(emptyList()), SmartSort(seed = 42))

    @Test fun textFieldsAndOperatorsNormalizeAndDistinguishMissingValues() {
        val fields = mapOf(TextField.Composer to "Björk Guðmundsdóttir", TextField.Format to "FLAC",
            TextField.Folder to "Music/Albums", TextField.Show to "The Show", TextField.Author to "An Author",
            TextField.Narrator to "A Narrator")
        val item = sample("x", fields = fields).item
        for ((field, value) in fields) {
            assertTrue(field.name, matches(FilterRule.Text(field, TextOperator.Is, normalizeSearch(value)), item))
            assertTrue(field.name, matches(FilterRule.Text(field, TextOperator.EndsWith, normalizeSearch(value).takeLast(3)), item))
            assertFalse(matches(FilterRule.Text(field, TextOperator.DoesNotContain, value), item))
            assertTrue(matches(FilterRule.Text(field, TextOperator.DoesNotContain, "missing"), item))
            assertFalse(matches(FilterRule.Text(field, TextOperator.IsEmpty, ""), item))
            assertTrue(matches(FilterRule.Text(field, TextOperator.IsSet, ""), item))
            val empty = sample("x").item
            assertTrue(matches(FilterRule.Text(field, TextOperator.IsEmpty, ""), empty))
            assertFalse(matches(FilterRule.Text(field, TextOperator.IsSet, ""), empty))
        }
    }

    @Test fun numericFieldsSupportRangesAndPresence() {
        val fields = mapOf(NumberField.TrackNumber to 3L, NumberField.DiscNumber to 2L, NumberField.Bitrate to 256_000L,
            NumberField.SampleRate to 48_000L, NumberField.FileSize to 1_200_000L, NumberField.Season to 2L,
            NumberField.EpisodeNumber to 11L, NumberField.Progress to 37L)
        val item = sample("x", numbers = fields).item
        for ((field, value) in fields) {
            assertTrue(field.name, matches(FilterRule.Number(field, NumberOperator.Equal, value), item))
            assertTrue(matches(FilterRule.Number(field, NumberOperator.NotBetween, value + 1, value + 10), item))
            assertFalse(matches(FilterRule.Number(field, NumberOperator.NotBetween, value - 1, value + 1), item))
            assertTrue(matches(FilterRule.Number(field, NumberOperator.IsSet, 0), item))
            assertTrue(matches(FilterRule.Number(field, NumberOperator.IsEmpty, 0), sample("empty").item))
        }
        assertNull(numberValue(NumberField.Progress, "101"))
        assertEquals("Opus", audioFormat("test.bin", "audio/opus"))
        assertEquals("MP3", audioFormat("test.MP3", null))
        assertEquals("AAC", audioFormat("test.m4a", null))
        assertEquals("OGG", audioFormat("test.ogg", null))
        assertEquals("FLAC", audioFormat("test.flac", null))
    }

    @Test fun calendarAndRelativeDatesCoverAllNewDateFields() {
        val fields = listOf(NumberField.Published, NumberField.Modified, NumberField.ReleaseDate, NumberField.LastSkipped)
        val item = sample("x", numbers = fields.associateWith { yesterday + 1200 }).item
        val stats = FilterStats(lastSkipped = yesterday + 1200)
        for (field in fields) {
            fun check(operator: NumberOperator, value: Long, end: Long = value, calendar: Boolean = false) =
                matches(FilterRule.Number(field, operator, value, end, calendarRange = calendar), item, stats)
            assertTrue(field.name, check(NumberOperator.Before, today))
            assertFalse(check(NumberOperator.After, yesterday))
            assertTrue(check(NumberOperator.After, yesterday - DAY_MILLIS))
            assertTrue(check(NumberOperator.InLast, 2 * DAY_MILLIS))
            assertTrue(check(NumberOperator.NotInLast, DAY_MILLIS / 2))
            assertFalse(check(NumberOperator.NotInLast, 2 * DAY_MILLIS))
            assertTrue(check(NumberOperator.Between, yesterday, yesterday, calendar = true))
            assertFalse(check(NumberOperator.NotBetween, yesterday, yesterday))
            assertTrue(check(NumberOperator.NotBetween, today, today))
        }
        assertEquals(calendarDate("1997-01-01"), releaseDateMillis(TrackMetadata(year = 1997)))
        assertEquals(calendarDate("1997-06-16"), releaseDateMillis(TrackMetadata(year = 1997, releaseDate = "1997-06-16T00:00:00Z")))
        assertEquals(calendarDate("2000-01-01"), releaseDateMillis(
            TrackMetadata(year = 1997, releaseDate = "1997-06-16").merged(TrackMetadata(year = 2000)),
        ))
        assertNull(calendarDate("2026-02-30"))
    }

    @Test fun recentPlayWindowAndRatingPresenceAreIndependentOfLifetimeTotals() {
        val item = sample("x").item
        val recent = FilterRule.Number(NumberField.RecentPlays, NumberOperator.Equal, 2, window = 2 * DAY_MILLIS)
        val history = FilterStats(plays = 99, rated = true, playEvents = listOf(today - 10 * DAY_MILLIS,
            today - 2 * DAY_MILLIS, yesterday, today + 1))
        assertTrue(matches(recent, item, history))
        assertFalse(matches(recent.copy(window = DAY_MILLIS), item, history))
        assertTrue(matches(FilterRule.Flag(FilterFlag.Rated), item, history))
        assertFalse(matches(FilterRule.Flag(FilterFlag.Rated), item))
        assertTrue(matches(FilterRule.Number(NumberField.Rating, NumberOperator.IsSet, 0), item, history))
        assertTrue(matches(FilterRule.Number(NumberField.Rating, NumberOperator.IsEmpty, 0), item))
    }

    @Test fun nestedGroupsAndMembershipResolveManualAndSmartPlaylistsWithCycles() {
        val entries = listOf(sample("A", year = 1992, fields = mapOf(TextField.Genre to "Rock")),
            sample("B", year = 1994, stats = FilterStats(rating = 4), fields = mapOf(TextField.Genre to "Jazz")),
            sample("C", year = 1988, stats = FilterStats(rating = 5), fields = mapOf(TextField.Genre to "Rock")))
        fun playlist(id: Long, vararg rules: FilterRule) =
            Playlist(id, "Playlist $id", emptyList(), blank.copy(ruleSet = FilterRuleSet(rules.toList())))
        val manual = Playlist(1, "Manual", listOf("A", "B"))
        val nested = playlist(2, FilterRule.Text(TextField.Genre, TextOperator.Is, "Rock"),
            FilterRule.Group(FilterRuleSet(listOf(FilterRule.Number(NumberField.Year, NumberOperator.Between, 1990, 1999),
                FilterRule.Number(NumberField.Rating, NumberOperator.GreaterOrEqual, 4)), RuleMatch.Any)))
        val playlists = listOf(manual, nested,
            playlist(3, FilterRule.Membership(1), FilterRule.Membership(2)),
            playlist(4, FilterRule.Membership(3, included = false)),
            playlist(5, FilterRule.Membership(6, included = false)),
            playlist(6, FilterRule.Group(FilterRuleSet(listOf(FilterRule.Membership(5))))),
            playlist(7, FilterRule.Membership(5, included = false)),
            playlist(8, FilterRule.Membership(999, included = false)),
            playlist(9, FilterRule.Membership(9, included = false)))
        val results = evaluatePlaylistMemberships(playlists.reversed(), entries, today, Sample::id, Sample::item, Sample::stats)
        assertEquals(listOf("A", "C"), results.getValue(2).map { it.id })
        assertEquals(listOf("A"), results.getValue(3).map { it.id })
        assertEquals(listOf("B", "C"), results.getValue(4).map { it.id })
        for (id in 5L..9L) assertTrue(results.getValue(id).isEmpty())
    }

    @Test fun everySortableNewFieldAndLibraryFieldWorksInBothDirections() {
        val newTextFields = setOf(SmartField.Composer, SmartField.Format, SmartField.Folder, SmartField.Show,
            SmartField.Author, SmartField.Narrator)
        val newNumbers = setOf(SmartField.TrackNumber, SmartField.DiscNumber, SmartField.ReleaseDate,
            SmartField.Bitrate, SmartField.SampleRate, SmartField.FileSize, SmartField.Modified, SmartField.LastSkipped,
            SmartField.RecentPlays, SmartField.Season, SmartField.EpisodeNumber, SmartField.Published, SmartField.Progress)
        for (field in newTextFields + newNumbers + librarySortFields + SmartField.Rated) {
            fun entry(id: String, value: Long, text: String) = sample(id,
                fields = field.text?.let { mapOf(it to text) }.orEmpty(), year = value, duration = value,
                numbers = field.number?.let { mapOf(it to value) }.orEmpty(),
                stats = FilterStats(plays = value, rating = if (field == SmartField.Rated) 0 else value,
                    added = value, lastPlayed = value, lastSkipped = value, rated = value > 1,
                    playEvents = List(value.toInt()) { yesterday }),
            )
            val a = entry("z", 1, "Alpha")
            val b = entry("a", 2, "Beta")
            fun order(direction: SmartDirection) = sortSmartEntries(listOf(b, a), SmartSort(field, direction), today,
                Sample::id, Sample::item, Sample::stats)
            assertEquals(field.name, listOf(a, b), order(SmartDirection.Ascending))
            assertEquals(field.name, listOf(b, a), order(SmartDirection.Descending))
        }
    }

    @Test fun threeSecondarySortKeysBreakTiesInOrder() {
        fun song(id: String, genre: String, artist: String, album: String, track: Long) =
            sample(id, fields = mapOf(TextField.Genre to genre, TextField.Artist to artist, TextField.Album to album),
                numbers = mapOf(NumberField.TrackNumber to track))
        val asc = SmartDirection.Ascending
        val playlist = blank.copy(sort = SmartSort(SmartField.Genre, asc, thenBy = listOf(
            SmartSortKey(SmartField.Artist, asc), SmartSortKey(SmartField.Album, asc),
            SmartSortKey(SmartField.TrackNumber, SmartDirection.Descending),
        )))
        val entries = listOf(song("5", "Rock", "A", "A", 1), song("4", "Jazz", "B", "A", 1),
            song("3", "Jazz", "A", "B", 1), song("2", "Jazz", "A", "A", 1), song("1", "Jazz", "A", "A", 2))
        assertEquals(listOf("1", "2", "3", "4", "5"), evaluate(playlist, entries).map { it.id })
    }

    @Test fun selectionOrderPrecedesDisplaySortAndAllLimitUnitsWork() {
        val a = sample("A", duration = 60_000, stats = FilterStats(plays = 1, added = 2, lastPlayed = 4, rating = 4),
            numbers = mapOf(NumberField.FileSize to 1_000_000L))
        val b = sample("B", duration = 3_600_000, stats = FilterStats(plays = 10, added = 1, lastPlayed = 3, rating = 3),
            numbers = mapOf(NumberField.FileSize to 3_000_000L))
        val c = sample("C", duration = 30_000, stats = FilterStats(plays = 5, added = 4, lastPlayed = 2, rating = 5),
            numbers = mapOf(NumberField.FileSize to 300_000L))
        val items = listOf(a, b, c)
        fun limited(unit: SmartLimitUnit, amount: Int, selection: SmartSelection) =
            evaluate(blank.copy(limit = SmartLimit(unit, amount, selection)), items).map { it.id }
        assertEquals(listOf("B", "C"), limited(SmartLimitUnit.Items, 2, SmartSelection.MostPlayed))
        assertEquals(listOf("A"), limited(SmartLimitUnit.Items, 1, SmartSelection.LeastPlayed))
        assertEquals(listOf("C"), limited(SmartLimitUnit.Items, 1, SmartSelection.Added))
        assertEquals(listOf("A"), limited(SmartLimitUnit.Items, 1, SmartSelection.Played))
        assertEquals(listOf("C"), limited(SmartLimitUnit.Items, 1, SmartSelection.Rated))
        assertEquals(listOf("C"), limited(SmartLimitUnit.Minutes, 1, SmartSelection.MostPlayed))
        assertEquals(listOf("B"), limited(SmartLimitUnit.Hours, 1, SmartSelection.MostPlayed))
        assertEquals(listOf("C"), limited(SmartLimitUnit.MB, 1, SmartSelection.MostPlayed))
        val random = blank.copy(limit = SmartLimit(SmartLimitUnit.Items, 2, SmartSelection.Random))
        assertEquals(evaluate(random, items), evaluate(random, items.reversed()))
        assertEquals(2, evaluate(random, items).size)
    }

    @Test fun wholeAlbumsPadLimitsAndDedupeAndSkipUnratedAreOptional() {
        val a = sample("a", fields = mapOf(TextField.Title to "Café", TextField.Artist to "Artist"), album = "album",
            duration = 10_000, stats = FilterStats(rated = true))
        val b = sample("b", fields = mapOf(TextField.Title to "Cafe", TextField.Artist to "ARTIST"), album = "album",
            duration = 12_000)
        val c = sample("c", fields = mapOf(TextField.Title to "Cafe", TextField.Artist to "Artist"), album = "album",
            duration = 12_001, stats = FilterStats(rating = 5))
        val items = listOf(a, b, c)
        val album = blank.copy(ruleSet = FilterRuleSet(listOf(FilterRule.Number(NumberField.Duration, NumberOperator.Less, 11_000))),
            wholeAlbums = true, limit = SmartLimit(SmartLimitUnit.Items, 1))
        assertEquals(listOf(a, b, c), evaluate(album, items))
        assertEquals(listOf(a, c), evaluate(album.copy(noDuplicates = true), items))
        assertEquals(listOf(a, c), evaluate(blank.copy(skipUnrated = true), items))
    }

    @Test fun richDefinitionRoundTripsAndRetainsNestedUnknownPropertiesOnEdit() {
        val rule = FilterRule.Group(FilterRuleSet(listOf(FilterRule.Number(NumberField.RecentPlays, NumberOperator.Greater,
            4, window = 14 * DAY_MILLIS), FilterRule.Membership(7, false)), RuleMatch.Any))
        val smart = blank.copy(ruleSet = FilterRuleSet(listOf(rule)),
            sort = blank.sort.copy(thenBy = listOf(SmartSortKey(SmartField.Genre, SmartDirection.Descending))),
            limit = SmartLimit(SmartLimitUnit.MB, 20, SmartSelection.Random), wholeAlbums = true, noDuplicates = true,
            skipUnrated = true)
        val playlist = Playlist(8, "Test", emptyList(), smart)
        val encoded = PlaylistJson.encode(listOf(playlist)).replace("\"window\":1209600000", "\"window\":1209600000,\"future\":7")
        val decoded = PlaylistJson.decode(encoded).single()
        assertEquals(smart, decoded.smart)
        val updated = decoded.copy(smart = smart.copy(ruleSet = FilterRuleSet(listOf(rule.copy(
            rules = rule.rules.copy(match = RuleMatch.All),
        )))))
        val saved = PlaylistJson.encode(listOf(updated))
        assertTrue(saved.contains("\"future\":7"))
        assertEquals(updated.smart, PlaylistJson.decode(saved).single().smart)
    }

    @Test fun editorRoundTripsLegacyAndNewDateInputsAndTemplateRules() {
        val date = calendarDate("2026-01-01")!!
        val rules = listOf(
            FilterRule.Number(NumberField.AddedAge, NumberOperator.Between, DAY_MILLIS, 30 * DAY_MILLIS),
            FilterRule.Number(NumberField.ReleaseDate, NumberOperator.Between, date, date + DAY_MILLIS, calendarRange = true),
            FilterRule.Number(NumberField.Published, NumberOperator.After, date),
            FilterRule.Number(NumberField.LastSkipped, NumberOperator.IsEmpty, 0),
            FilterRule.Text(TextField.Folder, TextOperator.IsSet, ""),
            FilterRule.Number(NumberField.RecentPlays, NumberOperator.Less, 4, window = 90 * DAY_MILLIS),
        )
        for (rule in rules) assertEquals(rule, SmartRuleDraft.from(rule).rule())
        for (template in SmartTemplate.entries) {
            val session = template.session()
            assertEquals(template == SmartTemplate.Blank, session.rows.isEmpty())
            assertTrue(session.rows.all { it.rule() != null })
        }
    }

    @Test fun stickyGroupsKeepNormalizedLabelsAndOriginalPlaybackPositions() {
        val groups = musicGroups(listOf("Folk", "Fólk", "Rock", "rock", "Soul")) { it }
        assertEquals(listOf("Folk", "Rock", "Soul"), groups.map { it.label })
        assertEquals(listOf(0, 2, 4), groups.map { it.start })
        assertEquals(listOf(2, 2, 1), groups.map { it.entries.size })
    }

    private data class Sample(val id: String, val item: FilterItem, val stats: FilterStats)
    private fun sample(
        id: String, fields: Map<TextField, String> = emptyMap(), numbers: Map<NumberField, Long> = emptyMap(),
        year: Long? = null, duration: Long = 1_000, album: String? = null, stats: FilterStats = EMPTY_STATS,
    ) = Sample(id, FilterItem(FilterText(mapOf(TextField.Title to id) + fields), MediaKind.Music,
        year = year, duration = duration, numbers = numbers, albumKey = album), stats)

    private fun matches(rule: FilterRule, item: FilterItem, stats: FilterStats = EMPTY_STATS) =
        PreparedFilter(FilterRuleSet(listOf(rule)), today).matches(item, stats)

    private fun evaluate(smart: SmartPlaylist, entries: List<Sample>) =
        evaluateSmartPlaylist(smart, entries, today, Sample::id, Sample::item, Sample::stats)
}
