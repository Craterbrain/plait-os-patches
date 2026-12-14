package app.plait.batterylab

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import java.io.File

/** One battery reading. */
data class Sample(
    val wall: Long,
    val elapsed: Long,
    val level: Int,
    /** Remaining charge in µAh (the fuel gauge's counter: far finer than the percentage). */
    val chargeUah: Long,
    /** Battery current in µA as the driver reports it (its sign convention varies). */
    val currentUa: Long,
    val screenOn: Boolean,
    val plugged: Boolean,
)

/** A change (switched in Battery Lab, or marked done in Settings): the log splits into runs here. */
data class Event(val wall: Long, val elapsed: Long, val text: String, val active: List<String>)

/** A stretch on battery with one set of changes: what it used, overall and with the screen off. */
data class Run(
    val after: Event?,
    val samples: List<Sample>,
) {
    val start get() = samples.first()
    val end get() = samples.last()
    val hours get() = (end.elapsed - start.elapsed) / 3_600_000.0
    val usedMah get() = (start.chargeUah - end.chargeUah) / 1000.0
    val averageMa get() = if (hours > 0) usedMah / hours else 0.0
    val percentPerHour get() = if (hours > 0) (start.level - end.level) / hours else 0.0

    /** Only between two readings that both had the screen off (an approximation: it may have been on in between). */
    val screenOff: Pair<Double, Double>? get() {
        var mah = 0.0
        var h = 0.0
        for ((a, b) in samples.zipWithNext()) {
            if (!a.screenOn && !b.screenOn) {
                mah += (a.chargeUah - b.chargeUah) / 1000.0
                h += (b.elapsed - a.elapsed) / 3_600_000.0
            }
        }
        return if (h >= 0.25) mah / h to h else null
    }
}

/**
 * The drain log: a battery reading every 15 minutes (JobScheduler, so Doze may delay it; each reading has its own time
 * and the fuel gauge's charge counter, so delays don't skew the numbers), split into runs at every change.
 */
object DrainLog {
    private const val JOB_ID = 1
    private fun file(context: Context) = File(context.filesDir, "drain.csv")

    fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB_ID) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(context, SampleJob::class.java))
                .setPeriodic(15 * 60_000L)
                .setPersisted(true)
                .build()
        )
    }

    fun read(context: Context): Sample {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0 && scale > 0) l * 100 / scale else -1
        } ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val bm = context.getSystemService(BatteryManager::class.java)
        return Sample(
            System.currentTimeMillis(), SystemClock.elapsedRealtime(), level,
            bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            context.getSystemService(PowerManager::class.java).isInteractive,
            plugged,
        )
    }

    @Synchronized
    fun sample(context: Context) {
        val s = read(context)
        file(context).appendText("S,${s.wall},${s.elapsed},${s.level},${s.chargeUah},${s.currentUa},${if (s.screenOn) 1 else 0},${if (s.plugged) 1 else 0}\n")
    }

    @Synchronized
    fun event(context: Context, text: String, active: Set<String>) {
        sample(context)
        val clean = text.replace(',', ';').replace('\n', ' ')
        file(context).appendText("E,${System.currentTimeMillis()},${SystemClock.elapsedRealtime()},$clean,${active.joinToString(";")}\n")
        sample(context)
    }

    @Synchronized
    fun clear(context: Context) {
        file(context).delete()
    }

    /**
     * Runs, newest first: split at each change, at plugging in (charging isn't drain) and at a reboot (elapsed time
     * restarts, so a reading earlier than the one before it).
     */
    fun runs(context: Context): List<Run> {
        val lines = runCatching { file(context).readLines() }.getOrDefault(emptyList())
        val runs = mutableListOf<Run>()
        var event: Event? = null
        var current = mutableListOf<Sample>()
        fun close() {
            if (current.size >= 2) runs += Run(event, current.toList())
            current = mutableListOf()
        }
        for (line in lines) {
            val f = line.split(',')
            when (f.firstOrNull()) {
                "S" -> {
                    val s = runCatching {
                        Sample(f[1].toLong(), f[2].toLong(), f[3].toInt(), f[4].toLong(), f[5].toLong(), f[6] == "1", f[7] == "1")
                    }.getOrNull() ?: continue
                    val last = current.lastOrNull()
                    if (s.plugged || (last != null && s.elapsed < last.elapsed)) {
                        close()
                        if (s.plugged) continue
                    }
                    current += s
                }
                "E" -> {
                    // The reading taken just before the event ends the old run; the one after starts the new
                    close()
                    event = runCatching {
                        Event(f[1].toLong(), f[2].toLong(), f[3], f.getOrNull(4).orEmpty().split(';').filter { it.isNotEmpty() })
                    }.getOrNull()
                }
            }
        }
        close()
        return runs.reversed()
    }
}

class SampleJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        runCatching { DrainLog.sample(this) }
        return false
    }

    override fun onStopJob(params: JobParameters) = false
}
