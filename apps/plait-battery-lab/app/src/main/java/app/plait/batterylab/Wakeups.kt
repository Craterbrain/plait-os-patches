package app.plait.batterylab

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One kernel wake-up reason or wake lock since the last full charge. */
data class WakeEntry(val name: String, val ms: Long, val count: Long) {
    /** Broadcom Wi-Fi (bcmdhd: PCIe host wake, OOB IRQ, its wlan_* wake locks). */
    val wifi get() = WIFI.containsMatchIn(name)
    /** The Exynos modem's wake paths. */
    val modem get() = MODEM.containsMatchIn(name)

    private companion object {
        val WIFI = Regex("dhd|wlan|bcmdhd|wifi|wl_", RegexOption.IGNORE_CASE)
        val MODEM = Regex("cp2ap|s5100|rmnet|modem|cpif|shannon", RegexOption.IGNORE_CASE)
    }
}

data class Wakeups(val batteryHours: Double, val reasons: List<WakeEntry>, val kernelLocks: List<WakeEntry>) {
    val wifiWakes get() = reasons.filter { it.wifi }.sumOf { it.count }

    /**
     * Sultan's patch cuts the wake lock after each Wi-Fi host wake from 500 to 100 ms, so at most 0.4 s less awake per
     * Wi-Fi wake-up (less when something else keeps the phone awake anyway).
     */
    val oobSavedMinutesPerDay: Double
        get() = if (batteryHours > 0) wifiWakes / batteryHours * 24 * 0.4 / 60 else 0.0
}

/**
 * Reads `dumpsys batterystats -c --charged` through the broker (asked once: "dumpsys batterystats") and keeps the
 * since-last-charge kernel wake-up reasons ("wr") and kernel wake locks ("kwl"). Not `--checkin`: that hands over (and
 * deletes) Android's saved report of the PREVIOUS discharge cycle when there is one, so it showed old numbers.
 */
suspend fun readWakeups(): Result<Wakeups> = withContext(Dispatchers.IO) {
    val r = Broker.run("dumpsys", "batterystats", "-c", "--charged")
    if (!r.ok) return@withContext Result.failure(IllegalStateException(Lab.refusal(r)))
    var hours = 0.0
    val reasons = mutableListOf<WakeEntry>()
    val locks = mutableListOf<WakeEntry>()
    for (line in r.out.lineSequence()) {
        val f = splitCsv(line)
        // 9,<uid>,l,<section>,...: "l" is since the last charge
        if (f.size < 4 || f[2] != "l") continue
        when (f[3]) {
            "bt" -> hours = (f.getOrNull(5)?.toLongOrNull() ?: 0L) / 3_600_000.0   // battery realtime
            "wr" -> if (f.size >= 7) reasons += WakeEntry(f[4], f[5].toLongOrNull() ?: 0, f[6].toLongOrNull() ?: 0)
            "kwl" -> if (f.size >= 7) locks += WakeEntry(f[4], f[5].toLongOrNull() ?: 0, f[6].toLongOrNull() ?: 0)
        }
    }
    if (reasons.isEmpty() && locks.isEmpty()) {
        return@withContext Result.failure(IllegalStateException("no wake-up data in batterystats (just charged?)"))
    }
    Result.success(Wakeups(hours, reasons.sortedByDescending { it.count }, locks.sortedByDescending { it.ms }))
}

/** Checkin lines are comma-separated with double-quoted names that may contain commas. */
private fun splitCsv(line: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var quoted = false
    for (ch in line) {
        when {
            ch == '"' -> quoted = !quoted
            ch == ',' && !quoted -> { out += cur.toString(); cur.clear() }
            else -> cur.append(ch)
        }
    }
    out += cur.toString()
    return out
}
