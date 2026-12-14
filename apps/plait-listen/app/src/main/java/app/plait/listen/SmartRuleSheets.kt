package app.plait.listen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.plait.design.*

private val RuleCategory.icon get() = when (this) {
    RuleCategory.Availability -> PlaitIcon.Download
    RuleCategory.Listening -> PlaitIcon.History
    RuleCategory.Dates -> PlaitIcon.Calendar
    RuleCategory.Ratings -> PlaitIcon.Star
    RuleCategory.SongInfo -> PlaitIcon.Music
    RuleCategory.File -> PlaitIcon.Folder
    RuleCategory.Podcasts -> PlaitIcon.Podcasts
    RuleCategory.Books -> PlaitIcon.Book
    RuleCategory.Playlists -> PlaitIcon.QueueMusic
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RuleChooser(
    kinds: Set<MediaKind>, dismiss: () -> Unit, choose: (SmartRuleDraft) -> Unit, includeSuggestions: Boolean = true,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var all by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf<RuleCategory?>(null) }
    val fields = remember(query, kinds, all) { matchingRuleFields(query, kinds, all) }
    val presets = remember(query, kinds, all, includeSuggestions) {
        if (includeSuggestions) matchingSuggestedRules(query, kinds, all) else emptyList()
    }
    PlaitScrollSheet(dismiss, title = if (includeSuggestions) "Add rule" else "Choose field") {
        PlaitSearchField(query, { query = it }, "Search rules")
        if (kinds != ALL_MEDIA_KINDS) SmartChip("Show all", all) { all = !all }
        if (presets.isNotEmpty() && (category == null || query.isNotBlank())) {
            SectionLabel("Suggested")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(presets, key = { it.label }) { preset ->
                    RuleChip(preset.label) { choose(SmartRuleDraft.from(preset.rule)) }
                }
            }
        }
        when {
            query.isNotBlank() -> {
                if (fields.isEmpty() && presets.isEmpty()) Text("No matching rules")
                for ((group, choices) in fields.groupBy { it.category }.toSortedMap()) {
                    SectionLabel(group.label)
                    RuleFieldRows(group, choices, choose)
                }
            }
            category != null -> {
                val selected = requireNotNull(category)
                RuleChip("All categories") { category = null }
                SectionLabel(selected.label)
                val choices = fields.filter { it.category == selected }
                if (choices.isEmpty()) Text("No rules for this type")
                else RuleFieldRows(selected, choices, choose)
            }
            else -> SettingsGroup(sidePadding = 0.dp) {
                RuleCategory.entries.filter { group -> fields.any { it.category == group } }.forEach { group ->
                    row { SettingsRow(group.label, subtitle = group.description, icon = group.icon, onClick = { category = group }) }
                }
            }
        }
    }
}

@Composable
private fun RuleFieldRows(category: RuleCategory, fields: List<SmartField>, choose: (SmartRuleDraft) -> Unit) {
    SettingsGroup(sidePadding = 0.dp) {
        fields.forEach { field ->
            row { SettingsRow(field.label, subtitle = field.description, icon = category.icon, onClick = { choose(SmartRuleDraft.defaults(field)) }) }
        }
    }
}

@Composable
private fun RuleChip(label: String, click: () -> Unit) =
    PlaitActionChip(label, click, Modifier.minimumInteractiveComponentSize().widthIn(max = 280.dp))

private enum class RuleEdit { Field, Condition, Value, End, Unit, Window }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmartEditorRule(
    draft: SmartRuleDraft, playlists: List<Playlist>, kinds: Set<MediaKind>, values: Map<TextField, List<String>>,
    remove: () -> Unit, change: (SmartRuleDraft) -> Unit,
) {
    var edit by rememberSaveable { mutableStateOf<RuleEdit?>(null) }
    val field = draft.field
    val flag = field.flag
    val number = field.number
    val text = field.text
    val ageChoice = field.date && (draft.numberOperator.relativeChoice ||
        draft.numberOperator in setOf(NumberOperator.Greater, NumberOperator.Less))
    fun close() { edit = null }
    fun apply(next: SmartRuleDraft) { change(next); close() }
    val fieldLabel = when (field) {
        SmartField.Downloaded -> "Availability"
        SmartField.Unplayed -> "Playback"
        SmartField.Finished -> "Completion"
        SmartField.Rated -> "Rating status"
        SmartField.Chapters -> "Chapter markers"
        SmartField.Explicit -> "Advisory"
        else -> field.label
    }
    val condition = when {
        number != null -> draft.numberOperator.phrase(field.date, draft.calendarRange)
        text != null -> draft.textOperator.phrase
        field == SmartField.Membership -> if (draft.flag) "is in" else "is not in"
        field == SmartField.Chapters -> if (draft.flag) "has" else "has no"
        field in setOf(SmartField.Downloaded, SmartField.Finished, SmartField.Explicit) && !draft.flag -> "is not"
        else -> "is"
    }
    val value = when {
        field == SmartField.Type -> draft.kinds.joinToString(" or ") { it.label.lowercase() }.ifEmpty { "Choose type" }
        field == SmartField.Status -> draft.status.label.lowercase()
        field == SmartField.Membership -> playlists.firstOrNull { it.id == draft.playlistId }?.name ?: "Choose playlist"
        field == SmartField.Chapters -> "chapters"
        flag != null -> flagLabel(flag, if (condition == "is not") true else draft.flag).lowercase()
        ageChoice -> draft.value.ifEmpty { "Choose amount" }
        field == SmartField.Duration && draft.durationUnit != null -> draft.value.ifEmpty { "Choose duration" }
        else -> draft.valuePhrase()
    }
    PlaitCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                RuleChip(fieldLabel) { edit = RuleEdit.Field }
                RuleChip(condition) { edit = RuleEdit.Condition }
                val needsValue = when {
                    number != null -> !draft.numberOperator.noValue
                    text != null -> !draft.textOperator.noValue
                    else -> true
                }
                if (needsValue) RuleChip(value) { edit = RuleEdit.Value }
                if (number != null && draft.numberOperator.range) {
                    Text("and", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    RuleChip(if (draft.durationUnit != null) draft.end.ifEmpty { "Choose value" } else draft.valuePhrase(true)) {
                        edit = RuleEdit.End
                    }
                }
                if (needsValue && (ageChoice || field == SmartField.Duration)) {
                    val unit = if (ageChoice) (draft.ageUnit ?: AgeUnit.Days).label(draft.value.toLongOrNull() ?: 2)
                        else draft.durationUnit?.plural ?: "Units"
                    RuleChip("$unit ▾") { edit = RuleEdit.Unit }
                }
                if (field == SmartField.RecentPlays && needsValue) RuleChip("in the last ${draft.days} days") {
                    edit = RuleEdit.Window
                }
            }
            PlaitIconButton(PlaitIcon.Close, "Remove rule", remove)
        }
    }

    when (edit) {
        RuleEdit.Field -> RuleChooser(kinds, ::close, ::apply, includeSuggestions = false)
        RuleEdit.Condition -> when {
            text != null -> RuleChoiceSheet("Condition", TextOperator.entries, TextOperator::phrase, ::close) {
                apply(draft.copy(textOperator = it))
            }
            number != null -> {
                val operators = if (field.date) listOf(NumberOperator.InLast, NumberOperator.NotInLast, NumberOperator.Before,
                    NumberOperator.After, NumberOperator.Between, NumberOperator.IsSet, NumberOperator.IsEmpty, NumberOperator.NotBetween)
                else listOf(NumberOperator.Equal, NumberOperator.Greater, NumberOperator.Less, NumberOperator.Between,
                    NumberOperator.GreaterOrEqual, NumberOperator.LessOrEqual, NumberOperator.NotBetween,
                    NumberOperator.IsEmpty, NumberOperator.IsSet)
                RuleChoiceSheet("Condition", operators, { it.phrase(field.date) }, ::close) { apply(draft.withNumberOperator(it)) }
            }
            else -> RuleKindValue(draft, playlists, ::close, ::apply, condition = true)
        }
        RuleEdit.Value, RuleEdit.End -> {
            val last = edit == RuleEdit.End
            val current = if (last) draft.end else draft.value
            fun select(value: String) { apply(if (last) draft.copy(end = value) else draft.copy(value = value)) }
            when {
                draft.usesCalendar() -> RuleDateSheet(current, if (last) "End date" else "Date", ::close, ::select)
                field == SmartField.Rating -> RuleStarsSheet(current, ::close, ::select)
                text != null -> RuleValueSheet(field.label, current, values[text].orEmpty(), text in libraryValueFields,
                    numeric = false, ::close, ::select)
                number != null -> RuleValueSheet(field.label, current, emptyList(), false,
                    numeric = !field.date && field != SmartField.Duration || ageChoice, ::close, ::select)
                else -> RuleKindValue(draft, playlists, ::close, ::apply)
            }
        }
        RuleEdit.Unit -> if (field.date) {
            RuleChoiceSheet("Time unit", AgeUnit.entries, AgeUnit::plural, ::close) {
                val operator = if (draft.numberOperator in setOf(NumberOperator.Greater, NumberOperator.NotInLast)) {
                    NumberOperator.NotInLast
                } else NumberOperator.InLast
                apply(draft.withNumberOperator(operator).copy(ageUnit = it))
            }
        } else {
            RuleChoiceSheet("Duration unit", RuleDurationUnit.entries, RuleDurationUnit::plural, ::close) { unit ->
                val preferred = draft.durationUnit
                fun convert(value: String) = if (preferred == null) {
                    numberValue(NumberField.Duration, value)?.let { durationText(it, unit) }.orEmpty()
                } else value
                apply(draft.copy(value = convert(draft.value), end = convert(draft.end), durationUnit = unit))
            }
        }
        RuleEdit.Window -> RuleValueSheet("Days to count", draft.days, emptyList(), false, numeric = true, ::close) {
            apply(draft.copy(days = it))
        }
        null -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleKindValue(
    draft: SmartRuleDraft, playlists: List<Playlist>, dismiss: () -> Unit, choose: (SmartRuleDraft) -> Unit,
    condition: Boolean = false,
) {
    val flag = draft.field.flag
    when {
        flag != null -> RuleChoiceSheet(draft.field.label, listOf(true, false), { flagLabel(flag, it) }, dismiss) {
            choose(draft.copy(flag = it))
        }
        draft.field == SmartField.Membership && condition -> RuleChoiceSheet("Playlist membership", listOf(true, false),
            { if (it) "Is in playlist" else "Is not in playlist" }, dismiss) { choose(draft.copy(flag = it)) }
        draft.field == SmartField.Membership -> RuleChoiceSheet("Choose playlist", playlists, Playlist::name, dismiss) {
            choose(draft.copy(playlistId = it.id))
        }
        draft.field == SmartField.Status -> RuleChoiceSheet("Listening status", ListeningStatus.entries, ListeningStatus::label, dismiss) {
            choose(draft.copy(status = it))
        }
        else -> {
            var kinds by remember { mutableStateOf(draft.kinds) }
            PlaitScrollSheet(dismiss, title = "Type is") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaKind.entries.forEach { kind ->
                        SmartChip(kind.label, kind in kinds) {
                            kinds = if (kind in kinds) kinds - kind else kinds + kind
                        }
                    }
                }
                PlaitFilledButton(onClick = { choose(draft.copy(kinds = kinds)) }, enabled = kinds.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()) { Text("Apply") }
            }
        }
    }
}

@Composable
private fun <T> RuleChoiceSheet(title: String, items: List<T>, label: (T) -> String, dismiss: () -> Unit, choose: (T) -> Unit) {
    PlaitScrollSheet(dismiss, title = title) {
        if (items.isEmpty()) Text("No choices available")
        else SettingsGroup(sidePadding = 0.dp) {
            items.forEach { item -> row { SettingsRow(label(item), chevron = false, onClick = { choose(item) }) } }
        }
    }
}

@Composable
private fun RuleValueSheet(
    label: String, value: String, values: List<String>, searchable: Boolean, numeric: Boolean,
    dismiss: () -> Unit, choose: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf(if (searchable) "" else value) }
    PlaitScrollSheet(dismiss, title = label) {
        if (searchable) {
            PlaitSearchField(input, { input = it }, "Search or enter a value")
            val matches = remember(values, input) {
                val query = normalizeSearch(input)
                values.filter { query in normalizeSearch(it) }
            }
            if (matches.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(matches) { item ->
                    SettingsRow(item, value = "Selected".takeIf { item == value }, chevron = false, onClick = { choose(item) })
                }
            }
        } else SmartTextField(input, { input = it }, label, Modifier.fillMaxWidth(), numeric)
        PlaitFilledButton(onClick = { choose(input.trim()) }, enabled = input.isNotBlank(),
            modifier = Modifier.fillMaxWidth()) { Text(if (searchable) "Use typed value" else "Apply") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleDateSheet(value: String, label: String, dismiss: () -> Unit, choose: (String) -> Unit) {
    val date = calendarDate(value)?.takeIf { dayText(it).take(4).toIntOrNull() in 1..9999 }
    val year = date?.let { dayText(it).take(4).toInt() }
    val picker = rememberDatePickerState(initialSelectedDateMillis = date, yearRange = minOf(year ?: 1900, 1900)..maxOf(year ?: 2100, 2100))
    PlaitScrollSheet(dismiss, title = label) {
        DatePicker(picker, modifier = Modifier.fillMaxWidth(), title = null)
        PlaitFilledButton(onClick = { picker.selectedDateMillis?.let { choose(dayText(it)) } },
            enabled = picker.selectedDateMillis != null, modifier = Modifier.fillMaxWidth()) { Text("Apply") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleStarsSheet(value: String, dismiss: () -> Unit, choose: (String) -> Unit) {
    PlaitScrollSheet(dismiss, title = "Stars") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (stars in 0..5) {
                SmartChip("$stars ${if (stars == 1) "star" else "stars"}", value.toIntOrNull() == stars) {
                    choose(stars.toString())
                }
            }
        }
    }
}
