package app.plait.listen

import java.time.Instant
import java.time.ZoneId
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class SmartRuleEditorTest {
    private val now = Instant.parse("2024-03-31T18:00:00Z").toEpochMilli()
    private val utc = ZoneId.of("UTC")

    @Test fun ruleChipsRoundTripEveryFieldOperatorAndUnit() {
        val examples = buildList {
            for (field in TextField.entries) for (operator in TextOperator.entries) {
                add(FilterRule.Text(field, operator, if (operator.noValue) "" else "A title"))
                assertTrue(operator.phrase.isNotBlank())
            }
            for (field in NumberField.entries) for (operator in NumberOperator.entries) {
                val valid = if (field.isDate) true else operator !in setOf(
                    NumberOperator.InLast, NumberOperator.NotInLast, NumberOperator.Before, NumberOperator.After,
                )
                if (!valid) continue
                val calendar = field.isDate && operator in setOf(NumberOperator.Before, NumberOperator.After, NumberOperator.Between, NumberOperator.NotBetween)
                val first = if (operator.noValue) 0L else if (calendar) calendarDate("2024-01-01")!! else if (field.isDate) 5 * DAY_MILLIS else 3L
                val end = if (operator.range) first + if (calendar) DAY_MILLIS else 1 else first
                add(FilterRule.Number(field, operator, first, end, calendarRange = calendar && operator == NumberOperator.Between))
                assertTrue(operator.phrase(field.isDate).isNotBlank())
            }
            for (field in NumberField.entries.filter { it.isDate }) for (unit in AgeUnit.entries) {
                add(relativeRule(field, 1, unit))
                add(relativeRule(field, 2, unit, newer = false))
                assertEquals(unit.singular, unit.label(1))
                assertEquals(unit.plural, unit.label(2))
            }
            for (unit in RuleDurationUnit.entries) {
                add(FilterRule.Number(NumberField.Duration, NumberOperator.Between, unit.millis, 2 * unit.millis, durationUnit = unit))
            }
            for (flag in FilterFlag.entries) {
                add(FilterRule.Flag(flag))
                add(FilterRule.Flag(flag, false))
                assertNotEquals(flagLabel(flag, true), flagLabel(flag, false))
            }
            for (kind in MediaKind.entries) add(FilterRule.Type(setOf(kind)))
            for (status in ListeningStatus.entries) add(FilterRule.Status(status))
            add(FilterRule.Membership(98))
            add(FilterRule.Membership(98, false))
            add(FilterRule.Group(FilterRuleSet(listOf(FilterRule.Flag(FilterFlag.Downloaded), FilterRule.Flag(FilterFlag.Unplayed)), RuleMatch.Any)))
        }
        for (rule in examples) {
            val draft = SmartRuleDraft.from(rule).copy(original = null)
            assertEquals(rule.toString(), rule, draft.rule())
            val definition = SmartPlaylist(FilterRuleSet(listOf(rule)), SmartSort(seed = 2))
            assertTrue(explainPlaylist(definition).endsWith("."))
        }
    }

    @Test fun relativeDaysWeeksMonthsAndYearsEvaluateFromTheCalendar() {
        fun time(value: String) = Instant.parse(value).toEpochMilli()
        val cases = mapOf(
            AgeUnit.Days to "2024-03-30T18:00:00Z",
            AgeUnit.Weeks to "2024-03-24T18:00:00Z",
            AgeUnit.Months to "2024-02-29T18:00:00Z",
            AgeUnit.Years to "2023-03-31T18:00:00Z",
        )
        for ((unit, date) in cases) {
            val cutoff = time(date)
            assertEquals(cutoff, DatePeriod(1, unit).cutoff(now, utc))
            val newer = relativeRule(NumberField.AddedAge, 1, unit)
            val older = relativeRule(NumberField.AddedAge, 1, unit, newer = false)
            assertTrue(check(newer, item(MediaKind.Music, added = cutoff + 1)))
            assertFalse(check(newer, item(MediaKind.Music, added = cutoff)))
            assertTrue(check(older, item(MediaKind.Music, added = cutoff - 1)))
            assertFalse(check(older, item(MediaKind.Music, added = cutoff)))
            assertFalse(check(older, item(MediaKind.Music)))
        }
        val chicago = ZoneId.of("America/Chicago")
        assertEquals(time("2024-02-29T19:00:00Z"), DatePeriod(1, AgeUnit.Months).cutoff(now, chicago))
        val leap = time("2024-02-29T14:00:00Z")
        assertEquals(time("2023-02-28T14:00:00Z"), DatePeriod(1, AgeUnit.Years).cutoff(leap, utc))
    }

    @Test fun onlyStreamingEpisodesMatchNotDownloaded() {
        val show = PodcastShow(1, "https://example.test/feed", "Show", null, null, null, ShowSettings())
        val base = PodcastEpisode(1, 1, "Episode", "https://example.test/episode", "", null, null, null, null,
            null, null, EpisodeState.New, 0, null, null, false)
        val download = base.copy(downloadId = 4, localUri = "content://downloads/4")
        val linked = base.copy(localUri = "content://media/9", external = true)
        val queued = base.copy(downloadId = 5)
        val yes = FilterRule.Flag(FilterFlag.Downloaded)
        val no = yes.copy(value = false)
        for (local in listOf(item(MediaKind.Music), item(MediaKind.Book), download.filterItem(show), linked.filterItem(show))) {
            assertTrue(check(yes, local))
            assertFalse(check(no, local))
        }
        for (remote in listOf(base, queued)) {
            assertFalse(check(yes, remote.filterItem(show)))
            assertTrue(check(no, remote.filterItem(show)))
        }
        assertFalse(check(no, item(null)))
        assertEquals("Not downloaded", flagLabel(FilterFlag.Downloaded, false))
    }

    @Test fun tokenAliasesNegationLiteralsAndEditorSaveUseTheSameRules() {
        fun token(text: String) = parseFilter(text).tokens.single().rule
        for ((alias, flag) in mapOf("downloaded" to FilterFlag.Downloaded, "explicit" to FilterFlag.Explicit,
            "unplayed" to FilterFlag.Unplayed, "finished" to FilterFlag.Finished, "rated" to FilterFlag.Rated,
            "haschapters" to FilterFlag.HasChapters)) {
            assertEquals(FilterRule.Flag(flag), token(alias))
            assertEquals(FilterRule.Flag(flag, false), token("-$alias"))
            assertEquals(FilterRule.Flag(flag, false), token("not:$alias"))
        }
        assertEquals(FilterRule.Flag(FilterFlag.Unplayed, false), token("played"))
        assertEquals(relativeRule(NumberField.AddedAge, 2, AgeUnit.Weeks), token("added:<2w"))
        assertEquals(relativeRule(NumberField.AddedAge, 1, AgeUnit.Years, false), token("added:>1y"))
        assertEquals(relativeRule(NumberField.LastPlayedAge, 3, AgeUnit.Months, false), token("played:>3mo"))
        assertEquals(token("lastplayed:>3mo"), token("played:>3mo"))
        assertEquals(FilterRule.Number(NumberField.Played, NumberOperator.Greater, 5), token("played:>5"))
        val jan = calendarDate("2024-01-01")!!
        assertEquals(FilterRule.Number(NumberField.AddedAge, NumberOperator.Before, jan), token("added:<2024-01-01"))
        assertEquals(FilterRule.Number(NumberField.AddedAge, NumberOperator.After, jan), token("added:>2024-01-01"))
        assertTrue(check(token("added:>2024-01-01"), item(MediaKind.Music, added = jan + DAY_MILLIS)))
        assertFalse(check(token("added:>2024-01-01"), item(MediaKind.Music, added = jan + 1000)))
        assertTrue(parseFilter("added:>2024-02-30 -mystery").tokens.isEmpty())
        val parsed = parseFilter("jazz -downloaded added:<2w lastplayed:>3mo")
        val editor = SmartEditorSession.open(null, FilterRuleSet(parsed.rules))
        assertEquals(parsed.rules, editor.rows.mapNotNull { it.rule() })
    }

    @Test fun chooserFindsSynonymsAndHidesFieldsOutsideRequiredType() {
        val aliases = mapOf(
            "new" to SmartField.Added, "recent" to SmartField.Added, "latest" to SmartField.Added,
            "offline" to SmartField.Downloaded, "saved" to SmartField.Downloaded, "local" to SmartField.Downloaded,
            "stars" to SmartField.Rating, "favourite" to SmartField.Rating, "length" to SmartField.Duration,
            "long" to SmartField.Duration, "podcast" to SmartField.Show, "show" to SmartField.Show, "author" to SmartField.Author,
        )
        for ((query, field) in aliases) assertTrue(query, field in matchingRuleFields(query, ALL_MEDIA_KINDS, false))
        assertTrue(matchingRuleFields("writer", ALL_MEDIA_KINDS, false).containsAll(listOf(SmartField.Author, SmartField.Composer)))
        val type = FilterRule.Type(setOf(MediaKind.Music))
        val kinds = possibleKinds(FilterRuleSet(listOf(type)))
        assertEquals(setOf(MediaKind.Music), kinds)
        assertFalse(SmartField.Author in matchingRuleFields("", kinds, false))
        assertFalse(SmartField.Show in matchingRuleFields("", kinds, false))
        assertTrue(SmartField.Show in matchingRuleFields("", kinds, true))
        val optional = FilterRuleSet(listOf(type, FilterRule.Flag(FilterFlag.Unplayed)), RuleMatch.Any)
        assertEquals(ALL_MEDIA_KINDS, possibleKinds(optional))
    }

    @Test fun suggestedRulesArePreconfiguredAndLibrarySuggestionsNeedMatches() {
        val presets = matchingSuggestedRules("", ALL_MEDIA_KINDS, false)
        assertTrue(presets.size in 12..16)
        fun preset(label: String) = presets.first { it.label == label }.rule
        assertEquals(FilterRule.Flag(FilterFlag.Downloaded, false), preset("Not downloaded (streaming only)"))
        assertEquals(relativeRule(NumberField.AddedAge, 1, AgeUnit.Months), preset("Added in the last month"))
        assertEquals(relativeRule(NumberField.AddedAge, 1, AgeUnit.Years, false), preset("Added more than a year ago"))
        assertEquals(FilterRule.Number(NumberField.Rating, NumberOperator.GreaterOrEqual, 4), preset("Rated 4 stars or more"))
        assertEquals(FilterRule.Flag(FilterFlag.HasChapters), preset("Has chapters"))
        assertTrue(matchingSuggestedRules("", setOf(MediaKind.Music), false).none { it.label == "New episodes" })
        assertTrue(smartSuggestions(emptyList(), now, utc).isEmpty())
        val inputs = listOf(
            SuggestionItem(item(MediaKind.Music, added = now - 2 * DAY_MILLIS, genre = "Jazz")),
            SuggestionItem(item(MediaKind.Podcast).copy(status = ListeningStatus.NotStarted, downloaded = true,
                numbers = mapOf(NumberField.Published to now - 70 * DAY_MILLIS))),
        )
        val suggestions = smartSuggestions(inputs, now, utc)
        assertEquals(setOf("Downloaded episodes you haven’t played", "Songs added this month",
            "Unplayed from your top genre (Jazz)", "Episodes older than a month, not played"), suggestions.map { it.name }.toSet())
        for (suggestion in suggestions) assertTrue(inputs.any { PreparedFilter(suggestion.rules, now, utc).matches(it.item, it.stats) })
        assertTrue(smartSuggestions(listOf(SuggestionItem(item(MediaKind.Music), FilterStats(plays = 2))), now, utc).isEmpty())
    }

    @Test fun explanationsDescribeConditionsSortLimitsAndGroups() {
        val definition = SmartPlaylist(FilterRuleSet(listOf(FilterRule.Type(setOf(MediaKind.Podcast)),
            FilterRule.Flag(FilterFlag.Downloaded), relativeRule(NumberField.Published, 2, AgeUnit.Weeks, false))),
            SmartSort(SmartField.Published, SmartDirection.Descending), SmartLimit(SmartLimitUnit.Items, 20))
        val text = explainPlaylist(definition)
        assertTrue(text.startsWith("Podcast episodes"))
        assertTrue(text.contains("that are downloaded"))
        assertTrue(text.contains("published date is older than 2 weeks"))
        assertTrue(text.contains("newest first"))
        assertTrue(text.endsWith("up to 20 items."))
        val group = FilterRule.Group(FilterRuleSet(listOf(FilterRule.Membership(45, false), FilterRule.Flag(FilterFlag.Rated)), RuleMatch.Any))
        val nested = explainPlaylist(definition.copy(ruleSet = FilterRuleSet(listOf(group)))) { "Weekend" }
        assertTrue(nested.contains("(the item is outside Weekend or the item is rated)"))
    }

    @Test fun oldJsonRemainsUnchangedAndNewPeriodAndDurationUnitsRoundTrip() {
        val legacy = """
            [{"id":1,"name":"Days","kind":"smart","rules":[{"field":"AddedAge","operator":"InLast","value":2592000000,
              "future":9}],"sort":{"field":"Added","direction":"Descending"},"unknown":true},
             {"id":2,"name":"Ordinary","tracks":["song"],"extra":3}]
        """.trimIndent()
        val old = PlaylistJson.decode(legacy)
        val session = SmartEditorSession.open(old.first())
        val unchanged = old.first().copy(smart = old.first().smart!!.copy(
            ruleSet = FilterRuleSet(session.rows.mapNotNull { it.rule() }, session.match)))
        assertEquals(JSONArray(legacy).toString(), PlaylistJson.encode(listOf(unchanged, old[1])))
        assertEquals(legacy, PlaylistJson.encodePreservingSource(listOf(unchanged, old[1]), legacy))
        val edited = unchanged.copy(smart = unchanged.smart!!.copy(ruleSet = FilterRuleSet(listOf(
            relativeRule(NumberField.AddedAge, 6, AgeUnit.Months, false), FilterRule.Number(NumberField.Duration,
                NumberOperator.Greater, 3_600_000, durationUnit = RuleDurationUnit.Hours),
        ))))
        val encoded = PlaylistJson.encode(listOf(edited))
        val restored = PlaylistJson.decode(encoded).single()
        assertEquals(edited.smart, restored.smart)
        assertTrue(encoded.contains("\"unit\":\"Months\""))
        assertTrue(encoded.contains("\"future\":9"))
        assertEquals("6 months", SmartEditorSession.open(restored).rows.first().valuePhrase())
    }

    @Test fun valuesPreserveLibrarySpellingAndGroupEquivalentNames() {
        val fields = listOf(FilterItem(FilterText(mapOf(TextField.Genre to "Électronique", TextField.Artist to "The Band"))),
            FilterItem(FilterText(mapOf(TextField.Genre to "Electronique")), contextText = FilterText(mapOf(TextField.Show to "The Show"))))
        val values = ruleLibraryValues(fields)
        assertEquals(listOf("Électronique"), values[TextField.Genre])
        assertEquals(listOf("The Show"), values[TextField.Show])
        assertTrue(values[TextField.Folder].orEmpty().isEmpty())
    }

    private fun item(kind: MediaKind?, added: Long? = null, genre: String? = null) =
        FilterItem(FilterText(mapOf(TextField.Genre to genre)), kind, added = added)

    private fun check(rule: FilterRule, item: FilterItem) = PreparedFilter(FilterRuleSet(listOf(rule)), now, utc).matches(item)
}
