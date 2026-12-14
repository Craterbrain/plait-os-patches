package app.plait.listen

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class SmartPlaylistTest {
    private val now = 1_800_000_000_000L

    @Test fun loadsLegacy040PlaylistsIncludingDuplicatesAndEmptyEntries() {
        val old = requireNotNull(javaClass.getResourceAsStream("/playlists/v0.4.0.json")).bufferedReader().use { it.readText() }
        val playlists = PlaylistJson.decode(old)
        assertEquals(2, playlists.size)
        assertEquals("Late night", playlists[0].name)
        assertEquals(listOf(
            "content://media/external/audio/media/18",
            "content://media/external/audio/media/42",
            "content://media/external/audio/media/18",
        ), playlists[0].trackIds)
        assertNull(playlists[0].smart)
        assertTrue(playlists[1].trackIds.isEmpty())
        assertEquals(playlists.map { it.trackIds }, PlaylistJson.decode(PlaylistJson.encode(playlists)).map { it.trackIds })
    }

    @Test fun savesRuleDefinitionsAndRetainsUnknownFieldsAfterEditing() {
        val source = """
            [{
              "id":30,"name":"A list","kind":"smart","match":"all","tracks":["obsolete"],
              "future": {"retain":true},
              "rules":[
                {"field":"Genre","operator":"Contains","value":"rock","futureRuleHint":7},
                {"field":"FutureField","operator":"Something","value":{"nested":true}}
              ],
              "sort":{"field":"Title","direction":"Random","seed":42,"futureSort":"pending"},
              "limit":{"unit":"Items","amount":3,"futureLimit":true}
            }]
        """.trimIndent()
        val initial = PlaylistJson.decode(source).single()
        val smart = requireNotNull(initial.smart)
        val edited = initial.copy(name = "Changed", smart = smart.copy(
            ruleSet = FilterRuleSet(listOf(FilterRule.Text(TextField.Genre, TextOperator.Contains, "jazz"))),
            limit = SmartLimit(SmartLimitUnit.Items, 4),
        ))
        val json = PlaylistJson.encode(listOf(edited))
        val saved = JSONArray(json).getJSONObject(0)
        assertEquals("smart", saved.getString("kind"))
        assertFalse(saved.has("tracks"))
        assertTrue(saved.getJSONObject("future").getBoolean("retain"))
        val rules = saved.getJSONArray("rules")
        assertEquals(7, rules.getJSONObject(0).getInt("futureRuleHint"))
        assertTrue(rules.getJSONObject(1).getJSONObject("value").getBoolean("nested"))
        assertEquals("pending", saved.getJSONObject("sort").getString("futureSort"))
        assertTrue(saved.getJSONObject("limit").getBoolean("futureLimit"))
        assertEquals(edited.smart, PlaylistJson.decode(json).single().smart)
    }

    @Test fun usesStableRandomOrderAndPreservesRelativeOrderWhenAnItemIsAdded() {
        val list = List(50) { sample("item " + it, 10_000) }
        val playlist = SmartPlaylist(FilterRuleSet(emptyList()), SmartSort(direction = SmartDirection.Random, seed = 42))
        val before = resolve(playlist, list).map { it.name }
        val after = resolve(playlist, list.reversed() + sample("new", 20_000)).map { it.name }
        assertEquals(before, after.filterNot { it == "new" })
        assertNotEquals(before, resolve(playlist.copy(sort = playlist.sort.copy(seed = 43)), list).map { it.name })
    }

    @Test fun evaluatesAllOrAnyRuleAndAppliesBothLimitsAfterSorting() {
        val items = listOf(
            sample("A", 50_000, MediaKind.Podcast, explicit = true),
            sample("B", 50_000, MediaKind.Music),
            sample("C", 10_000, MediaKind.Music, explicit = true),
            sample("D", 5_000, MediaKind.Music),
        )
        val rules = listOf(FilterRule.Type(setOf(MediaKind.Music)), FilterRule.Flag(FilterFlag.Explicit))
        val playlist = SmartPlaylist(FilterRuleSet(rules), SmartSort(direction = SmartDirection.Descending))
        assertEquals(listOf("C"), resolve(playlist, items).map { it.name })
        val any = playlist.copy(ruleSet = FilterRuleSet(rules, RuleMatch.Any))
        assertEquals(listOf("D", "C"), resolve(any.copy(limit = SmartLimit(SmartLimitUnit.Items, 2)), items).map { it.name })
        assertEquals(listOf("D", "C"), resolve(any.copy(limit = SmartLimit(SmartLimitUnit.Minutes, 1)), items).map { it.name })
    }

    @Test fun builtInsUseTheLiveStateAndAreEncodable() {
        val list = listOf(
            sample("New music", 10_000, added = now - DAY_MILLIS),
            sample("Played music", 10_000, stats = FilterStats(plays = 3)),
            sample("Unfinished book", 10_000, MediaKind.Book, status = ListeningStatus.InProgress),
            sample("New episode", 10_000, MediaKind.Podcast, status = ListeningStatus.NotStarted),
        )
        val builtIns = PlaylistJson.decode(PlaylistJson.encode(BuiltInPlaylist.entries.mapIndexed { index, preset ->
            preset.create(index + 1L)
        }))
        assertEquals(listOf("New music", "Played music", "New music", "Unfinished book", "New episode"),
            builtIns.map { resolve(requireNotNull(it.smart), list).single().name })
        val recentlyAdded = requireNotNull(builtIns.first().smart)
        assertTrue(resolve(recentlyAdded, list.filterNot { it.name == "New music" }).isEmpty())
    }

    private data class Sample(val name: String, val item: FilterItem, val stats: FilterStats)

    private fun sample(
        name: String, duration: Long, kind: MediaKind = MediaKind.Music,
        explicit: Boolean = false, status: ListeningStatus? = null, added: Long? = null, stats: FilterStats = EMPTY_STATS,
    ) = Sample(name, FilterItem(FilterText(mapOf(TextField.Title to name)), kind = kind,
        duration = duration, explicit = explicit, status = status, added = added), stats)

    private fun resolve(playlist: SmartPlaylist, items: List<Sample>) =
        evaluateSmartPlaylist(playlist, items, now, Sample::name, Sample::item, Sample::stats)
}
