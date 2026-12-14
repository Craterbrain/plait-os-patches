package app.plait.batterylab

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What Battery Lab knows about a change on this phone right now. */
data class TweakState(
    /** On, off, or unknown (the broker isn't reachable or refused the read). */
    val on: Boolean?,
    /** The current value(s) in words, or why they couldn't be read. */
    val detail: String?,
    /** The broker's message when the last switch failed. */
    val error: String? = null,
)

data class ReadingValue(val reading: Reading, val value: String?, val error: String?)

/**
 * Applies and reverts the "Now" changes through the broker, remembering each setting's previous value so "off" puts
 * back exactly what was there, and reads what the ROM items are set to now.
 */
class Lab(private val context: Context) {
    private val prefs = context.getSharedPreferences("lab", Context.MODE_PRIVATE)

    /** Changes Battery Lab switched on (and has not put back). */
    fun applied(): Set<String> = prefs.getStringSet("applied", null).orEmpty().toSet()

    /** ROM and kernel items ticked for the next build. */
    fun wanted(): Set<String> = prefs.getStringSet("wanted", null).orEmpty().toSet()

    fun setWanted(id: String, want: Boolean) {
        prefs.edit().putStringSet("wanted", if (want) wanted() + id else wanted() - id).apply()
    }

    private fun setApplied(id: String, on: Boolean) {
        prefs.edit().putStringSet("applied", if (on) applied() + id else applied() - id).apply()
    }

    suspend fun read(tweak: Tweak): TweakState = withContext(Dispatchers.IO) {
        if (!Broker.allowed()) return@withContext TweakState(null, null)
        when (val how = tweak.how) {
            is How.Setting -> {
                val values = how.keys.map { k -> k to Broker.run("settings", "get", k.namespace, k.key) }
                val failed = values.firstOrNull { !it.second.ok }
                if (failed != null) TweakState(null, null, refusal(failed.second))
                else TweakState(
                    values.all { (k, r) -> same(r.out, k.on) },
                    values.joinToString(" · ") { (k, r) -> "${k.key} = ${r.out.ifEmpty { "unset" }}" },
                )
            }
            is How.Command -> {
                val r = Broker.run(*how.read.toTypedArray())
                if (r.ok) TweakState(how.isOn(r.out), r.out.lines().firstOrNull()) else TweakState(null, null, refusal(r))
            }
            is How.DeviceConfig -> {
                val values = how.values.map { (k, v) -> Triple(k, v, Broker.run("cmd", "device_config", "get", how.namespace, k)) }
                val failed = values.firstOrNull { !it.third.ok }
                if (failed != null) TweakState(null, null, refusal(failed.third))
                else {
                    val set = values.count { (_, v, r) -> r.out == v }
                    TweakState(set == values.size, if (set == 0) "Android's defaults" else "$set of ${values.size} timings set")
                }
            }
            is How.OpenSettings -> {
                val read = how.read ?: return@withContext TweakState(null, null)
                val r = Broker.run(*read.toTypedArray())
                TweakState(null, if (r.ok) how.readLabel?.invoke(r.out) ?: r.out else null)
            }
            is How.Group -> {
                val states = how.members.mapNotNull { id -> TWEAKS.find { it.id == id } }.map { it to read(it) }
                val error = states.firstNotNullOfOrNull { it.second.error }
                TweakState(
                    if (states.any { it.second.on == null }) null else states.all { it.second.on == true },
                    states.joinToString(" · ") { (t, st) -> "${t.title}: ${when (st.on) { true -> "on"; false -> "off"; null -> "?" }}" },
                    error,
                )
            }
            else -> TweakState(null, null)
        }
    }

    /** Switches [tweak] on or off; returns the new state (with the broker's message when it refused). */
    suspend fun set(tweak: Tweak, on: Boolean): TweakState = withContext(Dispatchers.IO) {
        val failure = apply(tweak, on)
        if (failure == null) {
            DrainLog.event(context, "${if (on) "On" else "Off"}: ${tweak.title}", applied())
            read(tweak)
        } else {
            read(tweak).copy(error = refusal(failure))
        }
    }

    /** Switches [tweak] (and a group's members) through the broker; returns the broker's refusal, if any. */
    private fun apply(tweak: Tweak, on: Boolean): Broker.Result? {
        val failure: Broker.Result? = when (val how = tweak.how) {
            is How.Group -> how.members.mapNotNull { id -> TWEAKS.find { it.id == id } }
                .firstNotNullOfOrNull { apply(it, on) }
            is How.Setting -> {
                var bad: Broker.Result? = null
                for (k in how.keys) {
                    val prevKey = "prev.${k.namespace}.${k.key}"
                    val r = if (on) {
                        // Remember what was there the first time, so turning it off restores it exactly
                        if (!prefs.contains(prevKey)) {
                            val now = Broker.run("settings", "get", k.namespace, k.key)
                            if (!now.ok) { bad = now; break }
                            prefs.edit().putString(prevKey, now.out.takeIf { it.isNotEmpty() && it != "null" } ?: NONE).apply()
                        }
                        Broker.run("settings", "put", k.namespace, k.key, k.on)
                    } else {
                        val prev = prefs.getString(prevKey, null)
                        val r = when (prev) {
                            null -> Broker.run("settings", "put", k.namespace, k.key, k.offFallback)
                            NONE -> Broker.run("settings", "delete", k.namespace, k.key)
                            else -> Broker.run("settings", "put", k.namespace, k.key, prev)
                        }
                        if (r.ok) prefs.edit().remove(prevKey).apply()
                        r
                    }
                    if (!r.ok) { bad = r; break }
                }
                bad
            }
            is How.Command -> Broker.run(*(if (on) how.apply else how.revert).toTypedArray()).takeIf { !it.ok }
            is How.DeviceConfig -> {
                var bad: Broker.Result? = null
                for ((k, v) in how.values) {
                    val r = if (on) Broker.run("cmd", "device_config", "put", how.namespace, k, v)
                    else Broker.run("cmd", "device_config", "delete", how.namespace, k)
                    if (!r.ok) { bad = r; break }
                }
                bad
            }
            else -> null
        }
        if (failure == null) setApplied(tweak.id, on)
        return failure
    }

    /** Marks a change made in Android's own screens, so the drain log splits there too. */
    fun markDone(tweak: Tweak) {
        DrainLog.event(context, "Changed in Settings: ${tweak.title}", applied())
    }

    suspend fun readings(tweak: Tweak): List<ReadingValue> = withContext(Dispatchers.IO) {
        val how = tweak.how as? How.Rom ?: return@withContext emptyList()
        how.reads.map { reading ->
            if (!Broker.allowed()) return@map ReadingValue(reading, null, null)
            val r = Broker.run(*reading.cmd.toTypedArray())
            when {
                r.ok && r.out.isNotEmpty() -> ReadingValue(reading, r.out.lines().first().trim(), null)
                r.ok -> ReadingValue(reading, null, "empty")
                else -> ReadingValue(reading, null, refusal(r))
            }
        }
    }

    /** The ticked ROM and kernel items with what the phone reads now, for sending to whoever builds the ROM. */
    suspend fun requestList(): String {
        val picked = TWEAKS.filter { it.id in wanted() }
        return buildString {
            append("Battery Lab: changes for the next PlaitOS build\n\n")
            if (picked.isEmpty()) append("(nothing ticked)\n")
            for (t in picked) {
                append("- [").append(t.how.path.badge).append("] ").append(t.title).append(" (dossier ").append(t.chapter).append(")\n")
                when (val how = t.how) {
                    is How.Rom -> {
                        append("  Change: ").append(how.change).append('\n')
                        for (v in readings(t)) {
                            append("  ").append(v.reading.label).append(": now ")
                                .append(v.value ?: "unreadable${v.error?.let { " ($it)" } ?: ""}")
                                .append(", stock ").append(v.reading.stock ?: "?")
                                .append(", target ").append(v.reading.target).append('\n')
                        }
                    }
                    is How.Kernel -> append("  Change: ").append(how.change).append('\n')
                    else -> Unit
                }
            }
            val on = TWEAKS.filter { it.id in applied() }
            if (on.isNotEmpty()) {
                append("\nSwitched on now in Battery Lab: ").append(on.joinToString(", ") { it.title }).append('\n')
            }
        }
    }

    companion object {
        private const val NONE = "\u0000unset"

        private fun same(value: String, on: String): Boolean =
            value == on || (value.toDoubleOrNull() != null && value.toDoubleOrNull() == on.toDoubleOrNull())

        /** The broker's refusal in a short line. */
        fun refusal(r: Broker.Result): String =
            (r.err.ifEmpty { r.out }.lines().firstOrNull { it.isNotBlank() } ?: "exit ${r.exit}").take(160)
    }
}
