package app.plait.listen

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate

internal data class SmartRuleDraft(
    val field: SmartField = SmartField.Title,
    val textOperator: TextOperator = TextOperator.Contains,
    val numberOperator: NumberOperator = NumberOperator.Equal,
    val value: String = "",
    val end: String = "",
    val kinds: Set<MediaKind> = setOf(MediaKind.Music),
    val flag: Boolean = true,
    val status: ListeningStatus = ListeningStatus.NotStarted,
    val group: ArrayList<SmartRuleDraft>? = null,
    val match: RuleMatch = RuleMatch.All,
    val playlistId: Long? = null,
    val days: String = "30",
    val calendarRange: Boolean = true,
    val ageUnit: AgeUnit? = null,
    val durationUnit: RuleDurationUnit? = null,
    val original: FilterRule? = null,
) : Serializable {
    fun rule(): FilterRule? {
        group?.let { rows ->
            val rules = rows.mapNotNull(SmartRuleDraft::rule)
            return if (rules.isEmpty() || rules.size != rows.size) null else FilterRule.Group(FilterRuleSet(rules, match))
        }
        if (field == SmartField.Membership) return playlistId?.let { FilterRule.Membership(it, flag) }
        field.text?.let { return value.takeIf { it.isNotBlank() || textOperator.noValue }?.let { text ->
            FilterRule.Text(field.text, textOperator, text)
        } }
        field.number?.let { number ->
            val previous = original as? FilterRule.Number
            // Untouched legacy values retain their precise representation and any stored display metadata.
            if (previous != null && from(previous) == this) return previous
            fun parse(text: String) = when {
                usesCalendar() -> calendarDate(text)
                ageUnit != null && numberOperator.relativeChoice -> text.toLongOrNull()?.takeIf { it in 1..999_999 }
                durationUnit != null -> durationMillis(text, durationUnit)
                else -> numberValue(number, text)
            }
            val first = if (numberOperator.noValue) 0L else parse(value) ?: return null
            val last = if (numberOperator.range) parse(end)?.takeIf { it >= first } ?: return null else first
            val window = if (number == NumberField.RecentPlays) {
                numberValue(NumberField.AddedAge, days)?.takeIf { it > 0 } ?: return null
            } else 30 * DAY_MILLIS
            val period = ageUnit?.takeIf { number.isDate && numberOperator.relativeChoice }?.let { DatePeriod(first, it) }
            return FilterRule.Number(number, numberOperator, first, last, window,
                field.date && numberOperator == NumberOperator.Between && calendarRange,
                period, durationUnit)
        }
        field.flag?.let { return FilterRule.Flag(it, flag) }
        return if (field == SmartField.Type) kinds.takeIf(Set<MediaKind>::isNotEmpty)?.let { FilterRule.Type(it) }
        else FilterRule.Status(status)
    }

    fun usesCalendar() = field.date && (numberOperator in setOf(NumberOperator.Before, NumberOperator.After, NumberOperator.NotBetween) ||
        numberOperator == NumberOperator.Between && calendarRange)

    fun withNumberOperator(operator: NumberOperator): SmartRuleDraft {
        val selected = copy(numberOperator = operator, calendarRange = true,
            ageUnit = if (field.date && operator.relativeChoice) ageUnit ?: AgeUnit.Days else null)
        if (usesCalendar() != selected.usesCalendar()) return selected.copy(value = "", end = "")
        if (ageUnit == null && selected.ageUnit != null) {
            val amount = numberValue(NumberField.AddedAge, value)
                ?.takeIf { it % DAY_MILLIS == 0L }?.div(DAY_MILLIS)
            return selected.copy(value = amount?.toString().orEmpty(), end = "")
        }
        return selected
    }

    companion object {
        fun defaults(field: SmartField) = SmartRuleDraft(
            field, numberOperator = when {
                field.date -> NumberOperator.InLast
                field == SmartField.Duration -> NumberOperator.Greater
                else -> NumberOperator.Equal
            },
            ageUnit = AgeUnit.Days.takeIf { field.date },
            durationUnit = RuleDurationUnit.Minutes.takeIf { field == SmartField.Duration },
            value = "30".takeIf { field.date }.orEmpty(),
        )

        fun from(rule: FilterRule): SmartRuleDraft = when (rule) {
            is FilterRule.Text -> SmartRuleDraft(SmartField.entries.first { it.text == rule.field },
                textOperator = rule.operator, value = rule.value)
            is FilterRule.Number -> {
                val field = SmartField.entries.first { it.number == rule.field }
                val draft = SmartRuleDraft(field, numberOperator = rule.operator,
                    ageUnit = rule.period?.unit, durationUnit = rule.durationUnit,
                    days = if (rule.window % DAY_MILLIS == 0L) (rule.window / DAY_MILLIS).toString() else "${rule.window}ms",
                    calendarRange = rule.calendarRange, original = rule)
                draft.copy(
                    value = if (rule.period != null) rule.period.amount.toString() else draft.numberText(rule.value),
                    end = draft.numberText(rule.end),
                )
            }
            is FilterRule.Group -> SmartRuleDraft(group = ArrayList(rule.rules.rules.map(::from)), match = rule.rules.match)
            is FilterRule.Membership -> SmartRuleDraft(SmartField.Membership, playlistId = rule.playlistId, flag = rule.included)
            is FilterRule.Type -> SmartRuleDraft(SmartField.Type, kinds = rule.kinds)
            is FilterRule.Flag -> SmartRuleDraft(SmartField.entries.first { it.flag == rule.flag }, flag = rule.value)
            is FilterRule.Status -> SmartRuleDraft(SmartField.Status, status = rule.status)
        }
    }

    private fun numberText(number: Long): String = when {
        numberOperator.noValue -> ""
        usesCalendar() -> dayText(number)
        durationUnit != null -> durationText(number, durationUnit)
        field.date && number % DAY_MILLIS == 0L -> (number / DAY_MILLIS).toString()
        (field.date || field == SmartField.Duration) && number % 1_000L == 0L -> "${number / 1_000}s"
        field.date || field == SmartField.Duration -> "${number}ms"
        else -> number.toString()
    }
}

internal fun dayText(value: Long) = LocalDate.ofEpochDay(Math.floorDiv(value, DAY_MILLIS)).toString()

internal fun durationText(value: Long, unit: RuleDurationUnit): String =
    BigDecimal.valueOf(value).divide(BigDecimal.valueOf(unit.millis), 9, java.math.RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()

private val durationInput = Regex("[0-9]{1,12}(?:\\.[0-9]{1,9})?")

private fun durationMillis(value: String, unit: RuleDurationUnit): Long? {
    val amount = value.trim().takeIf(durationInput::matches)?.toBigDecimalOrNull() ?: return null
    return runCatching { amount.multiply(BigDecimal.valueOf(unit.millis)).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact() }.getOrNull()
}

internal val TextOperator.noValue get() = this == TextOperator.IsEmpty || this == TextOperator.IsSet
internal val NumberOperator.noValue get() = this == NumberOperator.IsEmpty || this == NumberOperator.IsSet
internal val NumberOperator.range get() = this == NumberOperator.Between || this == NumberOperator.NotBetween
internal val NumberOperator.relativeChoice get() = this == NumberOperator.InLast || this == NumberOperator.NotInLast

internal fun NumberOperator.phrase(date: Boolean, calendar: Boolean = true): String = when (this) {
    NumberOperator.Equal -> if (date) "is exactly" else "is"
    NumberOperator.Greater -> if (date) "is older than" else "is more than"
    NumberOperator.GreaterOrEqual -> if (date) "is at least as old as" else "is at least"
    NumberOperator.Less -> if (date) "is newer than" else "is less than"
    NumberOperator.LessOrEqual -> if (date) "is at most as old as" else "is at most"
    NumberOperator.Between -> if (date && !calendar) "is between ages" else "is between"
    NumberOperator.InLast -> "is newer than"
    NumberOperator.NotInLast -> "is older than"
    NumberOperator.NotBetween -> "is outside"
    NumberOperator.Before -> "is before"
    NumberOperator.After -> "is after"
    NumberOperator.IsEmpty -> "is not set"
    NumberOperator.IsSet -> "is set"
}

internal val TextOperator.phrase get() = when (this) {
    TextOperator.Is -> "is"
    TextOperator.IsNot -> "isn’t"
    TextOperator.Contains -> "contains"
    TextOperator.StartsWith -> "starts with"
    TextOperator.DoesNotContain -> "doesn’t contain"
    TextOperator.EndsWith -> "ends with"
    TextOperator.IsEmpty -> "is empty"
    TextOperator.IsSet -> "isn’t empty"
}

internal val ListeningStatus.label get() = when (this) {
    ListeningStatus.NotStarted -> "Not started"
    ListeningStatus.InProgress -> "In progress"
    ListeningStatus.Finished -> "Finished"
}

internal val MediaKind.label get() = when (this) {
    MediaKind.Music -> "Music"
    MediaKind.Book -> "Book"
    MediaKind.Podcast -> "Podcast episode"
}

internal fun flagLabel(flag: FilterFlag, value: Boolean) = when (flag) {
    FilterFlag.Downloaded -> if (value) "Downloaded" else "Not downloaded"
    FilterFlag.Unplayed -> if (value) "Unplayed" else "Played"
    FilterFlag.Finished -> if (value) "Finished" else "Not finished"
    FilterFlag.Rated -> if (value) "Rated" else "Unrated"
    FilterFlag.Explicit -> if (value) "Explicit" else "Not explicit"
    FilterFlag.HasChapters -> if (value) "Has chapters" else "No chapters"
}

internal fun SmartRuleDraft.valuePhrase(endpoint: Boolean = false): String {
    val text = if (endpoint) end else value
    if (text.isEmpty()) return if (usesCalendar()) "Choose date" else "Choose value"
    val amount = text.toLongOrNull()
    val units = ageUnit
    val duration = durationUnit
    return when {
        units != null && amount != null -> "$text ${units.label(amount)}"
        duration != null -> "$text ${if (text.toBigDecimalOrNull()?.compareTo(BigDecimal.ONE) == 0) duration.singular else duration.plural}"
        field.date && !usesCalendar() && amount != null -> "$text ${AgeUnit.Days.label(amount)}"
        field == SmartField.Rating && amount != null -> "$text ${if (amount == 1L) "star" else "stars"}"
        field == SmartField.Duration -> numberValue(NumberField.Duration, text)?.let {
            when {
                it % RuleDurationUnit.Hours.millis == 0L -> "${it / RuleDurationUnit.Hours.millis} h"
                it % RuleDurationUnit.Minutes.millis == 0L -> "${it / RuleDurationUnit.Minutes.millis} min"
                else -> text
            }
        } ?: text
        else -> text
    }
}

internal fun explainPlaylist(playlist: SmartPlaylist, nameOf: (Long) -> String? = { null }): String {
    val rules = playlist.ruleSet
    val kinds = possibleKinds(rules)
    val subject = when (kinds.singleOrNull()) {
        MediaKind.Music -> "Songs"
        MediaKind.Book -> "Books"
        MediaKind.Podcast -> "Podcast episodes"
        null -> "Items"
    }
    val remaining = if (rules.match == RuleMatch.All && kinds.size == 1) rules.rules.filterNot { it is FilterRule.Type } else rules.rules
    val conjunction = if (rules.match == RuleMatch.All) " and " else " or "
    val conditions = if (remaining.isEmpty()) "" else if (remaining.any { it is FilterRule.Group || it is FilterRule.Type }) {
        remaining.joinToString(conjunction, prefix = " where ") { explainRule(it, nameOf) }
    } else {
        remaining.joinToString(conjunction, prefix = " ") {
            val condition = explainRule(it, nameOf)
            when {
                condition.startsWith("the item is ") -> "that are " + condition.removePrefix("the item is ")
                condition.startsWith("the item has ") -> "that have " + condition.removePrefix("the item has ")
                else -> "whose $condition"
            }
        }
    }
    val order = if (playlist.sort.direction == SmartDirection.Random) "in random order" else {
        val keys = listOf(SmartSortKey(playlist.sort.field, playlist.sort.direction)) + playlist.sort.thenBy
        if (keys.size == 1 && playlist.sort.field.date) {
            val by = when (playlist.sort.field) {
                SmartField.Added -> ""
                else -> " by ${playlist.sort.field.label.lowercase()}"
            }
            (if (playlist.sort.direction == SmartDirection.Descending) "newest first" else "oldest first") + by
        } else keys.joinToString(", then ") { "by ${it.field.label.lowercase()} ${it.direction.name.lowercase()}" }
    }
    val limit = playlist.limit?.let {
        val unit = when (it.unit) {
            SmartLimitUnit.Items -> if (it.amount == 1) "item" else "items"
            SmartLimitUnit.Minutes -> if (it.amount == 1) "minute" else "minutes"
            SmartLimitUnit.Hours -> if (it.amount == 1) "hour" else "hours"
            SmartLimitUnit.MB -> "MB"
        }
        ", up to ${it.amount} $unit" + (it.selection?.let { selected -> ", selected by ${selected.label.lowercase()}" }.orEmpty())
    }.orEmpty()
    return subject + conditions + ", $order$limit" + (if (playlist.wholeAlbums) ", keeping whole albums" else "") +
        (if (playlist.noDuplicates) ", without duplicates" else "") + (if (playlist.skipUnrated) ", skipping unrated items" else "") + "."
}

private fun explainRule(rule: FilterRule, nameOf: (Long) -> String?): String = when (rule) {
    is FilterRule.Group -> rule.rules.rules.joinToString(if (rule.rules.match == RuleMatch.All) " and " else " or ",
        prefix = "(", postfix = ")") { explainRule(it, nameOf) }
    is FilterRule.Type -> "type is ${rule.kinds.joinToString(" or ") { it.label.lowercase() }}"
    is FilterRule.Flag -> when (rule.flag) {
        FilterFlag.HasChapters -> "the item " + if (rule.value) "has chapters" else "has no chapters"
        else -> "the item is ${flagLabel(rule.flag, rule.value).lowercase()}"
    }
    is FilterRule.Membership -> "the item is ${if (rule.included) "in" else "outside"} ${nameOf(rule.playlistId) ?: "playlist ${rule.playlistId}"}"
    is FilterRule.Status -> "listening status is ${rule.status.label.lowercase()}"
    is FilterRule.Text -> {
        val label = SmartRuleDraft.from(rule).field.label.lowercase()
        "$label ${rule.operator.phrase}" + if (rule.operator.noValue) "" else " “${rule.value}”"
    }
    is FilterRule.Number -> {
        val draft = SmartRuleDraft.from(rule)
        val operator = rule.operator
        val condition = "${draft.field.label.lowercase()} ${operator.phrase(draft.field.date, draft.calendarRange)}"
        condition + when {
            operator.noValue -> ""
            operator.range -> " ${draft.valuePhrase()} and ${draft.valuePhrase(true)}"
            else -> " ${draft.valuePhrase()}"
        } + if (rule.field == NumberField.RecentPlays && !operator.noValue) " in the last ${draft.days} days" else ""
    }
}
