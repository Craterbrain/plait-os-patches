package app.plait.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * Scheduled backups: at a chosen time, every day or once a week, the apps that already have a backup (and the phone
 * data) are backed up again, as "Back up now" does, then copied to the network share when one is set up.
 *
 * An exact alarm wakes the app at the time (Doze included); if the phone isn't charging yet (when that is asked for) it
 * looks again every 30 minutes for up to [WINDOW_HOURS] hours, then gives up until the next time. The backup itself runs
 * in [ScheduledBackupService], a foreground service, so it can take as long as it needs. It needs a standing backup
 * grant from Broker ("Allow backups without asking"), since nobody is there to answer a grant dialog at 2 AM.
 */
object BackupSchedule {
    private const val PREFS = "app"
    const val WINDOW_HOURS = 6L
    private const val RETRY_MINUTES = 30L
    const val ACTION_RUN = "app.plait.backup.SCHEDULED_BACKUP"
    const val EXTRA_DUE = "due"

    data class Settings(
        val enabled: Boolean = false,
        val hour: Int = 2,
        val minute: Int = 0,
        /** Null: every day; else once a week on that day. */
        val weekday: DayOfWeek? = null,
        val requireCharging: Boolean = true,
        /** Copy to the share only on an unmetered network (Wi-Fi, Ethernet); the phone's backup still runs. */
        val shareOnUnmetered: Boolean = true,
    )

    fun load(context: Context): Settings {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Settings(
            enabled = p.getBoolean("schedule_on", false),
            hour = p.getInt("schedule_hour", 2).coerceIn(0, 23),
            minute = p.getInt("schedule_minute", 0).coerceIn(0, 59),
            weekday = p.getInt("schedule_weekday", 0).takeIf { it in 1..7 }?.let(DayOfWeek::of),
            requireCharging = p.getBoolean("schedule_charging", true),
            shareOnUnmetered = p.getBoolean("schedule_unmetered", true),
        )
    }

    /** Saves [s] and sets (or cancels) the alarm to match. */
    fun save(context: Context, s: Settings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putBoolean("schedule_on", s.enabled)
            putInt("schedule_hour", s.hour)
            putInt("schedule_minute", s.minute)
            putInt("schedule_weekday", s.weekday?.value ?: 0)
            putBoolean("schedule_charging", s.requireCharging)
            putBoolean("schedule_unmetered", s.shareOnUnmetered)
        }
        arm(context)
    }

    /** The first time on or after [now] (exclusive) that matches the schedule. Pure, so it is unit-tested. */
    fun nextRun(now: ZonedDateTime, s: Settings): ZonedDateTime {
        val time = LocalTime.of(s.hour, s.minute)
        val today = now.toLocalDate()
        val date = s.weekday?.let { today.with(TemporalAdjusters.nextOrSame(it)) } ?: today
        val candidate = ZonedDateTime.ofLocal(date.atTime(time), now.zone, now.offset)
        if (candidate.isAfter(now)) return candidate
        val nextDate = if (s.weekday == null) date.plusDays(1) else date.plusWeeks(1)
        return ZonedDateTime.ofLocal(nextDate.atTime(time), now.zone, now.offset)
    }

    fun nextRunMillis(context: Context, now: Long = System.currentTimeMillis()): Long? {
        val s = load(context)
        if (!s.enabled) return null
        return nextRun(ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), ZoneId.systemDefault()), s).toInstant().toEpochMilli()
    }

    /** Sets the alarm for the next run, or cancels it when the schedule is off. */
    fun arm(context: Context) {
        val due = nextRunMillis(context)
        if (due == null) {
            alarms(context).cancel(pending(context, 0L))
            return
        }
        set(context, due, due)
    }

    /** Looks again in 30 minutes, if that is still within the window after [due]; false when the window is over. */
    fun retryLater(context: Context, due: Long): Boolean {
        val at = System.currentTimeMillis() + RETRY_MINUTES * 60_000
        if (at > due + WINDOW_HOURS * 3_600_000) return false
        set(context, at, due)
        return true
    }

    private fun set(context: Context, at: Long, due: Long) {
        val am = alarms(context)
        val pi = pending(context, due)
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun alarms(context: Context) = context.getSystemService(AlarmManager::class.java)

    private fun pending(context: Context, due: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context, 1,
            Intent(context, ScheduleReceiver::class.java).setAction(ACTION_RUN).putExtra(EXTRA_DUE, due),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Whether the phone is charging now (any source). */
    fun charging(context: Context): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        return battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    /** The result of the last scheduled run, for Home and Settings ("Backed up 38 of 38", "Skipped: not charging"). */
    fun lastResult(context: Context): Pair<Long, String>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = p.getLong("schedule_last_at", 0L).takeIf { it > 0 } ?: return null
        return at to p.getString("schedule_last_result", "").orEmpty()
    }

    fun recordResult(context: Context, text: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putLong("schedule_last_at", System.currentTimeMillis())
            putString("schedule_last_result", text)
        }
        ScheduledRun.resultVersion++
    }
}

/** What the screens need to know about a scheduled run in this process (the app and the service share it). */
object ScheduledRun {
    /** True while [ScheduledBackupService] is backing up: the screens hold off their own jobs meanwhile. */
    var running by mutableStateOf(false)
    var progress by mutableStateOf("")
    /** Bumped when a run ends, so Home re-reads the result and the archive lists. */
    var resultVersion by mutableStateOf(0)
}

/** The alarm, and the moments it has to be set again: after a reboot, an update of the app, or a clock change. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BackupSchedule.ACTION_RUN -> {
                val due = intent.getLongExtra(BackupSchedule.EXTRA_DUE, System.currentTimeMillis())
                val s = BackupSchedule.load(context)
                if (!s.enabled) return
                if (s.requireCharging && !BackupSchedule.charging(context)) {
                    if (!BackupSchedule.retryLater(context, due)) {
                        BackupSchedule.recordResult(context, "Skipped: the phone wasn't charging")
                        BackupSchedule.arm(context)
                    }
                    return
                }
                // The exact alarm lets the app start a foreground service from the background
                try {
                    context.startForegroundService(Intent(context, ScheduledBackupService::class.java).putExtra(BackupSchedule.EXTRA_DUE, due))
                } catch (e: IllegalStateException) {   // ForegroundServiceStartNotAllowedException: no exact alarm access
                    BackupSchedule.recordResult(context, "Didn't run: Android didn't let it start in the background")
                    BackupSchedule.arm(context)
                }
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> BackupSchedule.arm(context)
        }
    }
}
