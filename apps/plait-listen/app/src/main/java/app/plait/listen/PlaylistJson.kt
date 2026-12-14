package app.plait.listen

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Retain the original objects so a write only replaces fields this version understands. */
internal object PlaylistJson {
    fun decode(source: String): List<Playlist> {
        if (!boundedJson(source.toByteArray(Charsets.UTF_8))) throw JSONException("Invalid playlist JSON")
        val array = JSONArray(source)
        return List(array.length()) { index ->
            val value = array.getJSONObject(index)
            val id = value.getLong("id")
            val smart = if (value.optString("kind") == "smart") readSmart(value, id) else null
            val ids = value.optJSONArray("tracks")
            Playlist(id, value.getString("name"), if (smart == null && ids != null) {
                List(ids.length(), ids::getString)
            } else emptyList(), smart, value.optString("builtin").takeIf(String::isNotEmpty), value.toString())
        }
    }

    fun encode(playlists: List<Playlist>): String = JSONArray().apply {
        for (playlist in playlists) put(encodeOne(playlist))
    }.toString()

    /** Preserve the source's formatting when there is no semantic change to write. */
    fun encodePreservingSource(playlists: List<Playlist>, source: String?): String {
        val encoded = encode(playlists)
        return source?.takeIf { previous ->
            runCatching { encode(decode(previous)) == encoded }.getOrDefault(false)
        } ?: encoded
    }

    private fun encodeOne(playlist: Playlist): JSONObject {
        val out = playlist.originalJson?.let(::JSONObject) ?: JSONObject()
        if (playlist.originalJson != null && out.optLong("id") == playlist.id && out.optString("name") == playlist.name &&
            out.optString("builtin").takeIf(String::isNotEmpty) == playlist.builtin
        ) {
            val unchanged = if (playlist.smart != null) out.optString("kind") == "smart" && readSmart(out, playlist.id) == playlist.smart
            else out.optString("kind") != "smart" &&
                out.optJSONArray("tracks")?.values().orEmpty() == playlist.trackIds
            if (unchanged) return out
        }
        out.put("id", playlist.id).put("name", playlist.name)
        val smart = playlist.smart
        if (smart == null) {
            out.put("tracks", JSONArray(playlist.trackIds))
            return out
        }
        out.put("kind", "smart")
        out.remove("tracks")
        if (playlist.builtin == null) out.remove("builtin") else out.put("builtin", playlist.builtin)
        if (playlist.originalJson != null && readSmart(out, playlist.id) == smart) return out
        out.put("match", smart.ruleSet.match.name.lowercase())
        out.put("rules", writeRules(smart.ruleSet.rules, out.optJSONArray("rules")))
        val sort = out.optJSONObject("sort") ?: JSONObject()
        out.put("sort", sort.put("field", smart.sort.field.name).put("direction", smart.sort.direction.name)
            .put("seed", smart.sort.seed))
        val oldKeys = sort.optJSONArray("thenBy")
        sort.put("thenBy", JSONArray(smart.sort.thenBy.mapIndexed { index, key ->
            (oldKeys?.optJSONObject(index) ?: JSONObject()).put("field", key.field.name).put("direction", key.direction.name)
        }))
        out.put("wholeAlbums", smart.wholeAlbums).put("noDuplicates", smart.noDuplicates).put("skipUnrated", smart.skipUnrated)
        val limit = out.optJSONObject("limit") ?: JSONObject()
        if (smart.limit == null) {
            limit.remove("unit")
            limit.remove("amount")
        } else limit.put("unit", smart.limit.unit.name).put("amount", smart.limit.amount)
        if (smart.limit?.selection == null) limit.remove("selectedBy") else limit.put("selectedBy", smart.limit.selection.name)
        if (limit.length() == 0) out.remove("limit") else out.put("limit", limit)
        return out
    }

    private fun writeRules(newRules: List<FilterRule>, oldRulesInput: JSONArray?): JSONArray {
        val oldRules = oldRulesInput
        val previous = oldRules?.values().orEmpty()
        val known = previous.mapNotNull { raw -> (raw as? JSONObject)?.let { readRule(it)?.let { rule -> rule to raw } } }.toMutableList()
        val rules = JSONArray()
        for (rule in newRules) {
            val existing = known.indexOfFirst { it.first == rule }
            val raw = if (existing >= 0) known.removeAt(existing).second else {
                val related = known.indexOfFirst { ruleField(it.first) == ruleField(rule) }
                if (related >= 0) known.removeAt(related).second else JSONObject()
            }
            rules.put(writeRule(rule, raw))
        }
        previous.filter { it !is JSONObject || readRule(it) == null }.forEach(rules::put)
        return rules
    }

    private fun readSmart(value: JSONObject, seed: Long): SmartPlaylist {
        val sort = value.optJSONObject("sort")
        val limit = value.optJSONObject("limit")?.let { raw ->
            val unit = enum<SmartLimitUnit>(raw.optString("unit"))
            val amount = raw.optInt("amount")
            if (unit != null && amount > 0) SmartLimit(unit, amount, enum<SmartSelection>(raw.optString("selectedBy"))) else null
        }
        val rawRules = value.optJSONArray("rules")?.values().orEmpty()
        val rules = rawRules.mapNotNull { (it as? JSONObject)?.let(::readRule) }
        return SmartPlaylist(
            FilterRuleSet(rules, enum<RuleMatch>(value.optString("match")) ?: RuleMatch.All),
            SmartSort(enum<SmartField>(sort?.optString("field")) ?: SmartField.Title,
                enum<SmartDirection>(sort?.optString("direction")) ?: SmartDirection.Ascending,
                sort?.optLong("seed", seed) ?: seed,
                sort?.optJSONArray("thenBy")?.values().orEmpty().take(3).mapNotNull {
                    val raw = it as? JSONObject ?: return@mapNotNull null
                    val field = enum<SmartField>(raw.optString("field")) ?: return@mapNotNull null
                    val direction = enum<SmartDirection>(raw.optString("direction")) ?: return@mapNotNull null
                    SmartSortKey(field, direction)
                }),
            limit, hasUnknownRules = rules.size != rawRules.size,
            wholeAlbums = value.optBoolean("wholeAlbums"), noDuplicates = value.optBoolean("noDuplicates"),
            skipUnrated = value.optBoolean("skipUnrated"),
        )
    }

    private fun readRule(o: JSONObject): FilterRule? = try {
        val field = o.getString("field")
        val operator = o.optString("operator")
        when {
            field == "Group" -> {
                val values = o.getJSONArray("rules").values()
                val rules = values.mapNotNull { (it as? JSONObject)?.let(::readRule) }
                if (values.size != rules.size) null else FilterRule.Group(
                    FilterRuleSet(rules, enum<RuleMatch>(o.optString("match")) ?: RuleMatch.All),
                )
            }
            field == "Membership" -> FilterRule.Membership(o.getLong("playlist"), o.optBoolean("value", true))
            field == "Type" -> {
                val values = o.getJSONArray("value")
                val list = List(values.length()) { enum<MediaKind>(values.getString(it)) }
                if (list.isNotEmpty() && list.all { it != null }) FilterRule.Type(list.filterNotNull().toSet()) else null
            }
            field == "Status" -> enum<ListeningStatus>(o.optString("value"))?.let { FilterRule.Status(it) }
            enum<FilterFlag>(field) != null -> FilterRule.Flag(enum<FilterFlag>(field)!!, o.getBoolean("value"))
            enum<TextField>(field) != null -> enum<TextOperator>(operator)?.let {
                FilterRule.Text(enum<TextField>(field)!!, it, o.getString("value"))
            }
            enum<NumberField>(field) != null -> enum<NumberOperator>(operator)?.let {
                val start = o.getLong("value")
                val number = enum<NumberField>(field)!!
                val period = o.optJSONObject("period")?.let periodValue@{ period ->
                    val unit = enum<AgeUnit>(period.optString("unit")) ?: return@periodValue null
                    val amount = period.optLong("amount").takeIf { it in 1..999_999 } ?: return@periodValue null
                    DatePeriod(amount, unit)
                }
                if (o.has("period") && (period == null || !number.isDate || !it.relativeChoice)) return@let null
                FilterRule.Number(number, it, start, o.optLong("end", start),
                    o.optLong("window", 30 * DAY_MILLIS), o.optBoolean("calendarRange"), period,
                    enum<RuleDurationUnit>(o.optString("durationUnit")))
            }
            else -> null
        }
    } catch (_: JSONException) {
        null
    }

    private fun writeRule(rule: FilterRule, o: JSONObject): JSONObject {
        o.put("field", ruleField(rule))
        when (rule) {
            is FilterRule.Text -> o.put("operator", rule.operator.name).put("value", rule.value)
            is FilterRule.Number -> {
                o.put("operator", rule.operator.name).put("value", rule.value).put("end", rule.end).put("window", rule.window)
                    .put("calendarRange", rule.calendarRange)
                if (rule.period == null) o.remove("period") else o.put("period",
                    (o.optJSONObject("period") ?: JSONObject()).put("amount", rule.period.amount).put("unit", rule.period.unit.name))
                if (rule.durationUnit == null) o.remove("durationUnit") else o.put("durationUnit", rule.durationUnit.name)
            }
            is FilterRule.Group -> o.put("match", rule.rules.match.name)
                .put("rules", writeRules(rule.rules.rules, o.optJSONArray("rules")))
            is FilterRule.Membership -> o.put("playlist", rule.playlistId).put("value", rule.included)
            is FilterRule.Type -> o.put("value", JSONArray(rule.kinds.map { it.name }))
            is FilterRule.Flag -> o.put("value", rule.value)
            is FilterRule.Status -> o.put("value", rule.status.name)
        }
        return o
    }

    private fun ruleField(rule: FilterRule) = when (rule) {
        is FilterRule.Text -> rule.field.name
        is FilterRule.Number -> rule.field.name
        is FilterRule.Group -> "Group"
        is FilterRule.Membership -> "Membership"
        is FilterRule.Type -> "Type"
        is FilterRule.Flag -> rule.flag.name
        is FilterRule.Status -> "Status"
    }

    private fun JSONArray.values() = List(length()) { opt(it) ?: JSONObject.NULL }
    private inline fun <reified E : Enum<E>> enum(name: String?) = enumValues<E>().firstOrNull { it.name.equals(name, true) }
}
