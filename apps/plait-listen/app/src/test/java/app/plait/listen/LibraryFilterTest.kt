package app.plait.listen

import org.junit.Assert.*
import org.junit.Test
import kotlin.system.measureTimeMillis

class LibraryFilterTest {
    private val now = 1_800_000_000_000L
    private val song = FilterItem(
        FilterText(mapOf(
            TextField.Title to "Café at midnight",
            TextField.Artist to "The Natiónal",
            TextField.Album to "Róom on Fire",
            TextField.AlbumArtist to "Beyoncé",
            TextField.Genre to "Indie Röck",
            TextField.Author to "José",
        )),
        kind = MediaKind.Music, year = 1999, added = now - 5 * DAY_MILLIS, duration = 601_000,
    )
    private val book = FilterItem(
        FilterText(mapOf(
            TextField.Title to "La française", TextField.Author to "François", TextField.Narrator to "Élise",
        )),
        kind = MediaKind.Book, status = ListeningStatus.NotStarted, duration = 3_600_000,
    )
    private val episode = FilterItem(
        FilterText(mapOf(TextField.EpisodeTitle to "Résumé of a year")),
        kind = MediaKind.Podcast, status = ListeningStatus.Finished, downloaded = true, explicit = true,
        contextText = FilterText(mapOf(TextField.Show to "Rádio noir", TextField.Author to "Renée")),
    )

    @Test fun everyPlainWordMatchesAcrossFieldsAndIgnoresCaseAndAccents() {
        assertTrue(matches("CAFE national fire BEYONCE rock jose", song))
        assertFalse(matches("cafe national fire lie", song))
        assertTrue(matches("francois ELISE francaise", book))
        assertTrue(matches("resume radio renee", episode))
        assertFalse(matches("elise radio", book))
        assertTrue(matches("béyonce", song))
    }

    @Test fun readsQuotedFieldsWithSpacesAndEscapedQuotes() {
        val track = song.copy(text = FilterText(mapOf(TextField.Artist to "The \"National\"",
            TextField.Album to "Room on Fire", TextField.Genre to "Indie Rock")))
        assertTrue(matches("""artist:"the \"national\"" album:"room on" genre:"indie rock"""", track))
        assertTrue(matches("""ARTIST:"the national" album:"ROOM on" genre:rock""", song))
        assertFalse(matches("""artist:"national the"""", song))
        assertEquals("the \"national\"", (parseFilter("""artist:"the \"national\""""")
            .tokens.single().rule as FilterRule.Text).value)
    }

    @Test fun comparesNumbersDurationsAndDatesWithStrictAndInclusiveBounds() {
        val history = FilterStats(plays = 6, skips = 4, rating = 4)
        assertTrue(matches("year:1990..1999 added:<30d played:>5 skipped:>3 duration:>10m rating:>=4", song, history))
        assertFalse(matches("year:1990..1998", song))
        assertFalse(matches("played:>6", song, history))
        assertTrue(matches("played:>=6 rating:4 skipped:<=4", song, history))
        assertFalse(matches("added:<5d", song))
        assertTrue(matches("added:<=5d duration:601s", song))
        assertFalse(matches("added:<30d", song.copy(added = now + DAY_MILLIS)))
        assertFalse(matches("added:<30d", song.copy(added = null)))
        assertFalse(matches("duration:<5m", episode))
        assertFalse(matches("year:<1999", book))
        assertTrue(matches("played:0 skipped:0 rating:0", song))
        assertFalse(matches("played:0", song, history))
    }

    @Test fun bareAddedDurationMeansInTheLastNumberOfDays() {
        val old = song.copy(added = now - 31 * DAY_MILLIS)
        assertEquals(NumberOperator.InLast, (parseFilter("added:30d").tokens.single().rule as FilterRule.Number).operator)
        assertTrue(matches("added:30d", song))
        assertFalse(matches("added:30d", old))
        assertTrue(matches("added:>30d", old))
        assertFalse(matches("added:>30d", song))
    }

    @Test fun appliesTypeAndStateFlagsToTheRelevantKinds() {
        assertTrue(matches("type:music|book", song))
        assertTrue(matches("type:music|book", book))
        assertFalse(matches("type:music|book", episode))
        assertTrue(matches("type:podcast finished downloaded explicit", episode))
        assertFalse(matches("unplayed", episode))
        assertTrue(matches("unplayed", book))
        assertFalse(matches("unplayed", book.copy(status = ListeningStatus.InProgress)))
        assertTrue(matches("unplayed", song))
        assertFalse(matches("unplayed", song, FilterStats(plays = 1)))
        assertTrue(matches("downloaded", song))
        assertFalse(matches("played:0", book))
    }

    @Test fun malformedTokensStaySearchableAsPlainWords() {
        val text = "year:1999..1990 rating:>=6 added:<nonsense duration:>99999999999999h type:book|other artist: mood:blue"
        val parsed = parseFilter(text)
        assertTrue(parsed.tokens.isEmpty())
        assertEquals(text.split(' '), parsed.words)
        val item = song.copy(text = FilterText(mapOf(TextField.Title to text)))
        assertTrue(matches(text, item))
        assertFalse(matches(text, song))
        val recovered = parseFilter("artist:\"unclosed rating:>=4")
        assertEquals(listOf("artist:\"unclosed"), recovered.words)
        assertEquals("rating:>=4", recovered.tokens.single().label)
    }

    @Test fun removingOneChipKeepsOtherTokensAndQuotedText() {
        val input = """  café  artist:"the national"   artist:"the national"   genre:rock  """
        val parsed = parseFilter(input)
        assertEquals(listOf("cafe"), parsed.words)
        assertEquals(3, parsed.tokens.size)
        assertEquals("""  café  artist:"the national" genre:rock  """, parsed.tokens[1].removeFrom(input))
        assertEquals("""café  artist:"the national"   artist:"the national"""", parsed.tokens.last().removeFrom(input).trim())
        assertEquals("", parseFilter("unplayed").tokens.single().removeFrom("unplayed"))
    }

    @Test fun quotedFlagsStayLiteralAndStaleChipsCannotRemovePartOfANewValue() {
        val item = song.copy(text = FilterText(mapOf(TextField.Title to "A finished song")))
        assertTrue(matches("\"finished\"", item))
        assertFalse(matches("finished", item))
        val token = parseFilter("artist:cat").tokens.single()
        assertEquals("artist:cats", token.removeFrom("artist:cats"))
        assertEquals("", token.removeFrom(""))
    }

    @Test fun usesPersistedDatesAndExplicitStatusRules() {
        assertTrue(matches("added:<30d", song.copy(added = null), FilterStats(added = now - DAY_MILLIS)))
        val rules = FilterRuleSet(listOf(
            FilterRule.Number(NumberField.LastPlayedAge, NumberOperator.InLast, DAY_MILLIS),
            FilterRule.Status(ListeningStatus.InProgress),
        ))
        val filter = PreparedFilter(rules, now)
        val activeBook = book.copy(status = ListeningStatus.InProgress)
        assertTrue(filter.matches(activeBook, FilterStats(lastPlayed = now - 1_000)))
        assertFalse(filter.matches(activeBook))
        assertFalse(filter.matches(book, FilterStats(lastPlayed = now - 1_000)))
    }

    @Test fun evaluatesTypedSmartPlaylistRulesWithAllOrAnyMatching() {
        val rules = listOf(
            FilterRule.Text(TextField.AlbumArtist, TextOperator.StartsWith, "bEY"),
            FilterRule.Text(TextField.Genre, TextOperator.IsNot, "jazz"),
            FilterRule.Number(NumberField.Year, NumberOperator.Between, 1980, 1990),
        )
        assertFalse(PreparedFilter(FilterRuleSet(rules, RuleMatch.All), now).matches(song))
        assertTrue(PreparedFilter(FilterRuleSet(rules, RuleMatch.Any), now).matches(song))
        assertTrue(PreparedFilter(FilterRuleSet(rules.take(2)), now).matches(song))
        assertFalse(PreparedFilter(FilterRuleSet(listOf(FilterRule.Text(TextField.Genre, TextOperator.Is, "rock"))), now)
            .matches(song))
        assertTrue(matches("holiday national", song, contextTitle = "holiday mix"))
    }

    @Test fun filteringTenThousandIndexedTracksStaysWithinALooseBudget() {
        val library = List(10_000) { index ->
            song.copy(
                text = FilterText(mapOf(
                    TextField.Title to "Café session $index",
                    TextField.Artist to if (index % 2 == 0) "The Natiónal" else "Another artist",
                    TextField.Genre to if (index % 5 == 0) "Indie Röck" else "Jazz",
                    TextField.Album to "The archives",
                )),
                year = if (index % 4 == 0) 1999 else 2001,
            )
        }
        val rules = parseFilter("""cafe artist:"the national" genre:rock year:1990..1999 rating:>=4""").rules
        val filter = PreparedFilter(FilterRuleSet(rules), now)
        val rated = FilterStats(rating = 4)
        assertEquals(500, library.count { filter.matches(it, rated) })
        val elapsed = measureTimeMillis {
            repeat(10) { assertEquals(500, library.count { filter.matches(it, rated) }) }
        }
        assertTrue("Ten queries over 10,000 pre-indexed tracks took ${elapsed}ms", elapsed < 2_000)
    }

    private fun matches(text: String, item: FilterItem, stats: FilterStats = EMPTY_STATS, contextTitle: String? = null) =
        PreparedFilter(FilterRuleSet(parseFilter(text).rules), now).matches(item, stats, contextTitle)
}
