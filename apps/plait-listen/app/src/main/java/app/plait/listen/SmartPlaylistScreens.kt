package app.plait.listen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.plait.design.*
import java.io.Serializable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

internal data class SmartEditorSession(
    val id: Long?,
    val name: String,
    val match: RuleMatch,
    val rows: ArrayList<SmartRuleDraft>,
    val sort: SmartSort,
    val limit: SmartLimit?,
    val wholeAlbums: Boolean = false,
    val noDuplicates: Boolean = false,
    val skipUnrated: Boolean = false,
) : Serializable {
    companion object {
        fun open(playlist: Playlist?, filters: FilterRuleSet? = null, sort: SmartSort = SmartSort()): SmartEditorSession {
            val smart = playlist?.smart
            val rules = smart?.ruleSet ?: filters ?: FilterRuleSet(emptyList())
            return SmartEditorSession(playlist?.id, playlist?.name.orEmpty(), rules.match,
                ArrayList(rules.rules.map(SmartRuleDraft::from)), smart?.sort ?: sort, smart?.limit,
                smart?.wholeAlbums == true, smart?.noDuplicates == true, smart?.skipUnrated == true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartEditor(
    session: SmartEditorSession, modifier: Modifier, playlists: List<Playlist>,
    previewKeys: List<Any?>, libraryValues: Map<TextField, List<String>>, evaluate: suspend (SmartPlaylist) -> List<SmartEntry>,
    save: (String, SmartPlaylist) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(session.name) }
    var match by rememberSaveable { mutableStateOf(session.match) }
    var rows by rememberSaveable { mutableStateOf<List<SmartRuleDraft>>(session.rows.toList()) }
    var sort by rememberSaveable { mutableStateOf(session.sort) }
    var limitUnit by rememberSaveable { mutableStateOf(session.limit?.unit) }
    var limitText by rememberSaveable { mutableStateOf(session.limit?.amount?.toString().orEmpty()) }
    var selection by rememberSaveable { mutableStateOf(session.limit?.selection) }
    var wholeAlbums by rememberSaveable { mutableStateOf(session.wholeAlbums) }
    var noDuplicates by rememberSaveable { mutableStateOf(session.noDuplicates) }
    var skipUnrated by rememberSaveable { mutableStateOf(session.skipUnrated) }
    var addRule by rememberSaveable { mutableStateOf(false) }
    val choices = remember(playlists, session.id) { playlists.filter { it.id != session.id } }
    val rules = rows.mapNotNull(SmartRuleDraft::rule)
    val kinds = possibleKinds(FilterRuleSet(rules, match))
    val limit = limitText.toIntOrNull()?.takeIf { it > 0 }
    val validRules = rules.size == rows.size && (limitUnit == null || limit != null)
    val valid = name.isNotBlank() && validRules
    val definition = SmartPlaylist(FilterRuleSet(rules, match), sort,
        limitUnit?.let { unit -> limit?.let { SmartLimit(unit, it, selection) } },
        wholeAlbums = wholeAlbums, noDuplicates = noDuplicates, skipUnrated = skipUnrated)
    val preview by produceState<SmartPreview?>(null, definition, previewKeys, validRules) {
        if (!validRules) {
            value = null
            return@produceState
        }
        delay(250)
        value = withContext(Dispatchers.Default) {
            val entries = evaluate(definition)
            SmartPreview(entries.size, entries.sumOf { it.item.duration ?: 0 }, entries.take(5).map { it.title })
        }
    }

    val previewSummary = when {
        !validRules -> "Complete the rules to preview"
        else -> preview?.let { "${itemCount(it.count)} · ${elapsedTime(it.duration)}" } ?: "Updating…"
    }

    if (addRule) RuleChooser(kinds, { addRule = false }, { rule ->
        rows = ArrayList(rows).apply { add(rule) }
        addRule = false
    })
    Column(modifier.imePadding()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SmartTextField(name, { name = it }, "Name", Modifier.fillMaxWidth()) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmartChip("Match all", match == RuleMatch.All) { match = RuleMatch.All }
                    SmartChip("Match any", match == RuleMatch.Any) { match = RuleMatch.Any }
                }
            }
            itemsIndexed(rows) { index, draft ->
                val remove = { rows = ArrayList(rows).apply { removeAt(index) } }
                val change: (SmartRuleDraft) -> Unit = { rows = ArrayList(rows).apply { set(index, it) } }
                if (draft.group == null) SmartEditorRule(draft, choices, kinds, libraryValues, remove, change)
                else SmartRuleGroup(draft, choices, kinds, libraryValues, remove, change)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaitActionChip("Add rule", { addRule = true })
                    PlaitActionChip("Add group", { rows = ArrayList(rows).apply {
                        add(SmartRuleDraft(group = arrayListOf()))
                    } })
                }
            }
            item {
                SectionLabel("Explain")
                Text(explainPlaylist(definition) { id -> playlists.firstOrNull { it.id == id }?.name },
                    modifier = Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium)
            }
            item {
                SectionLabel("Sort")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (sort.direction != SmartDirection.Random) {
                        SmartPicker(sort.field.label, sortableSmartFields, { it.label }) { sort = sort.copy(field = it) }
                    }
                    SmartPicker(sort.direction.label, SmartDirection.entries, { it.label }) { sort = sort.copy(direction = it) }
                }
            }
            if (sort.direction != SmartDirection.Random) {
                itemsIndexed(sort.thenBy) { index, sortKey ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmartPicker("Then by ${sortKey.field.label.lowercase()}", sortableSmartFields, { it.label }) {
                            sort = sort.copy(thenBy = sort.thenBy.toMutableList().apply { set(index, sortKey.copy(field = it)) })
                        }
                        SmartPicker(sortKey.direction.label, SmartDirection.entries.filter { it != SmartDirection.Random }, { it.label }) {
                            sort = sort.copy(thenBy = sort.thenBy.toMutableList().apply { set(index, sortKey.copy(direction = it)) })
                        }
                        PlaitIconButton(PlaitIcon.Close, "Remove sort key",
                            { sort = sort.copy(thenBy = sort.thenBy.toMutableList().apply { removeAt(index) }) })
                    }
                }
                if (sort.thenBy.size < 3) item {
                    PlaitActionChip("Add sort key", {
                        sort = sort.copy(thenBy = sort.thenBy + SmartSortKey(SmartField.Title, SmartDirection.Ascending))
                    })
                }
            }
            item {
                SectionLabel("Limit")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmartChip("No limit", limitUnit == null) { limitUnit = null }
                    SmartLimitUnit.entries.forEach { unit ->
                        SmartChip(unit.name, limitUnit == unit) {
                            if (limitUnit == null) selection = SmartSelection.Random
                            limitUnit = unit
                        }
                    }
                }
                limitUnit?.let { unit ->
                    SmartTextField(limitText, { limitText = it }, unit.name, Modifier.fillMaxWidth(), numeric = true)
                    SectionLabel("Selected by")
                    SmartPicker(selection?.label ?: "Display order", listOf(null) + SmartSelection.entries,
                        { it?.label ?: "Display order" }) { selection = it }
                }
            }
            item {
                SettingsGroup(sidePadding = 0.dp) {
                    row { SwitchRow("Whole albums only", wholeAlbums, { wholeAlbums = it }) }
                    row { SwitchRow("No duplicates", noDuplicates, { noDuplicates = it }) }
                    row { SwitchRow("Skip unrated", skipUnrated, { skipUnrated = it }) }
                }
            }
            item {
                SectionLabel("Preview")
                PlaitCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val result = preview
                        Text(previewSummary)
                        if (validRules && result != null) {
                            result.titles.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 1) }
                        }
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(previewSummary, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                PlaitFilledButton(
                    onClick = { save(name.trim(), definition) },
                    enabled = valid, modifier = Modifier.fillMaxWidth(),
                ) { Text("Save") }
            }
        }
    }
}

private data class SmartPreview(val count: Int, val duration: Long, val titles: List<String>)
private val sortableSmartFields = SmartField.entries.filter { it != SmartField.Membership }
internal val SmartDirection.label get() = when (this) {
    SmartDirection.Ascending -> "Ascending"
    SmartDirection.Descending -> "Descending"
    SmartDirection.Random -> "Random"
}
@Composable
private fun SmartRuleGroup(
    draft: SmartRuleDraft, playlists: List<Playlist>, kinds: Set<MediaKind>, values: Map<TextField, List<String>>,
    remove: () -> Unit, change: (SmartRuleDraft) -> Unit,
) {
    val children = draft.group ?: return
    val allowed = kinds intersect possibleKinds(FilterRuleSet(children.mapNotNull(SmartRuleDraft::rule), draft.match))
    var add by rememberSaveable { mutableStateOf(false) }
    if (add) RuleChooser(allowed, { add = false }, { rule ->
        change(draft.copy(group = ArrayList(children).apply { add(rule) }))
        add = false
    })
    PlaitCard(Modifier.fillMaxWidth().padding(start = 12.dp)) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmartChip("Match all", draft.match == RuleMatch.All) { change(draft.copy(match = RuleMatch.All)) }
                SmartChip("Match any", draft.match == RuleMatch.Any) { change(draft.copy(match = RuleMatch.Any)) }
                Spacer(Modifier.weight(1f))
                PlaitIconButton(PlaitIcon.Close, "Remove group", remove)
            }
            children.forEachIndexed { index, rule ->
                val delete = { change(draft.copy(group = ArrayList(children).apply { removeAt(index) })) }
                val update: (SmartRuleDraft) -> Unit = { change(draft.copy(group = ArrayList(children).apply { set(index, it) })) }
                if (rule.group == null) SmartEditorRule(rule, playlists, allowed, values, delete, update)
                else SmartRuleGroup(rule, playlists, allowed, values, delete, update)
            }
            PlaitActionChip("Add rule", { add = true })
        }
    }
}

@Composable
internal fun SmartTextField(value: String, change: (String) -> Unit, label: String, modifier: Modifier, numeric: Boolean = false) {
    PlaitTextField(value, change, label, modifier,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text))
}

@Composable
internal fun SmartChip(label: String, selected: Boolean, click: () -> Unit) =
    PlaitFilterChip(label, selected, click, Modifier.minimumInteractiveComponentSize())

@Composable
private fun <T> SmartPicker(current: String, choices: List<T>, label: (T) -> String, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    PlaitActionChip(current, { expanded = true })
    if (expanded) PlaitScrollSheet({ expanded = false }, title = current) {
        SettingsGroup(sidePadding = 0.dp) {
            choices.forEach { choice ->
                row { SettingsRow(label(choice), chevron = false, onClick = { expanded = false; select(choice) }) }
            }
        }
    }
}

internal fun itemCount(size: Int) = if (size == 1) "1 item" else "$size items"

@Composable
internal fun SmartPlaylistPage(
    items: List<SmartEntry>?,
    hasUnknownRules: Boolean,
    modifier: Modifier,
    play: () -> Unit,
    open: (Int) -> Unit,
) {
    if (items == null) {
        Box(modifier, contentAlignment = Alignment.Center) { FilteringLibrary() }
        return
    }
    LazyColumn(modifier, contentPadding = PaddingValues(12.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StateChip("Smart", Tone.Accent)
                Text(itemCount(items.size), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                PlaitFilledButton(onClick = play, enabled = items.isNotEmpty()) { Text("Play") }
            }
        }
        if (hasUnknownRules) item {
            NoticeCard(Tone.Accent) { Text("This playlist has rules from a newer version.", Modifier.padding(16.dp)) }
        }
        itemsIndexed(items, key = { _, entry -> entry.key }) { index, entry ->
            PlaitGroupedRow(index, items.lastIndex) {
                ListRow(entry.title, subtitle = entry.description,
                    meta = entry.item.duration?.let(::elapsedTime),
                    lead = {
                        when (entry) {
                            is SmartEntry.Song -> CoverArt(entry.track.coverUri)
                            is SmartEntry.Book -> CoverArt(entry.book.artUri, fallbackIcon = PlaitIcon.Book, embeddedAudio = true)
                            is SmartEntry.Episode -> PodcastCover(entry.episode.image, entry.show.image)
                        }
                    },
                    onClick = { open(index) },
                )
            }
        }
    }
}

@Composable
internal fun NewPlaylistSheet(
    canRestore: Boolean,
    dismiss: () -> Unit,
    newPlaylist: () -> Unit,
    newSmart: () -> Unit,
    importPlaylist: () -> Unit,
    restore: () -> Unit,
) {
    PlaitScrollSheet(dismiss, title = "New") {
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Playlist", icon = PlaitIcon.QueueMusic, onClick = newPlaylist) }
            row { SettingsRow("Smart playlist", icon = PlaitIcon.Add, onClick = newSmart) }
            row { SettingsRow("Import", icon = PlaitIcon.Download, onClick = importPlaylist) }
        }
        if (canRestore) SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Restore built-in playlists", icon = PlaitIcon.Restart, onClick = restore, chevron = false) }
        }
    }
}


internal enum class SmartTemplate(val title: String) {
    Blank("Blank"), Rock("Rock from the 90s"), Unplayed("Unplayed this year"),
    Favourites("Favourites"), Podcasts("Long podcasts unplayed"), Books("Books in progress");

    fun session(): SmartEditorSession {
        val music = FilterRule.Type(setOf(MediaKind.Music))
        val unplayed = FilterRule.Flag(FilterFlag.Unplayed)
        val start = java.time.LocalDate.now().withDayOfYear(1).toEpochDay() * DAY_MILLIS
        val rules = when (this) {
            Blank -> emptyList()
            Rock -> listOf(music, FilterRule.Text(TextField.Genre, TextOperator.Contains, "Rock"),
                FilterRule.Number(NumberField.Year, NumberOperator.Between, 1990, 1999))
            Unplayed -> listOf(music, FilterRule.Group(FilterRuleSet(listOf(
                FilterRule.Number(NumberField.LastPlayedAge, NumberOperator.Before, start),
                unplayed,
            ), RuleMatch.Any)))
            Favourites -> listOf(FilterRule.Number(NumberField.Rating, NumberOperator.GreaterOrEqual, 4))
            Podcasts -> listOf(FilterRule.Type(setOf(MediaKind.Podcast)), unplayed,
                FilterRule.Number(NumberField.Duration, NumberOperator.Greater, 60 * 60_000L))
            Books -> listOf(FilterRule.Type(setOf(MediaKind.Book)), FilterRule.Status(ListeningStatus.InProgress))
        }
        return SmartEditorSession.open(null, FilterRuleSet(rules)).copy(name = if (this == Blank) "" else title)
    }
}

@Composable
internal fun SmartTemplateSheet(
    dismiss: () -> Unit, suggestions: List<SmartSuggestion>, open: (SmartEditorSession) -> Unit,
) {
    PlaitScrollSheet(dismiss, title = "Smart playlist") {
        if (suggestions.isNotEmpty()) {
            SectionLabel("Smart suggestions")
            SettingsGroup(sidePadding = 0.dp) {
                suggestions.forEach { suggestion ->
                    row { SettingsRow(suggestion.name, icon = PlaitIcon.Spark, onClick = {
                        open(SmartEditorSession.open(null, suggestion.rules, suggestion.sort).copy(name = suggestion.name))
                    }) }
                }
            }
            SectionLabel("Templates")
        }
        SettingsGroup(sidePadding = 0.dp) {
            SmartTemplate.entries.forEach { template ->
                row { SettingsRow(template.title, onClick = { open(template.session()) }) }
            }
        }
    }
}
