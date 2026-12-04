package app.plait.calendar

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.provider.CalendarContract
import android.provider.CalendarContract.CalendarAlerts
import android.text.format.DateUtils
import android.util.Log
import app.plait.design.PlaitIcon

/** The reminder times offered in the editor: minutes before a timed event starts. */
val TIMED_REMINDERS = listOf(0, 5, 10, 15, 30, 60, 120, 1440)

/** For an all-day event the minutes count back from midnight at its start: 900 is 9 AM the day before. */
val ALL_DAY_REMINDERS = listOf(-540, 900, 2340, 9540)

const val DEFAULT_TIMED_REMINDER = 10

fun reminderLabel(minutes: Int, allDay: Boolean): String {
    if (allDay) {
        // Days before, and the time of day that leaves (minutes back from midnight)
        val daysBefore = Math.floorDiv(minutes + 1439, 1440)
        val minuteOfDay = Math.floorMod(-minutes, 1440)
        val time = java.time.LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
            .format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
        return when (daysBefore) {
            0 -> "On the day, $time"
            1 -> "Day before, $time"
            7 -> "Week before, $time"
            else -> "$daysBefore days before, $time"
        }
    }
    return when {
        minutes == 0 -> "At start"
        minutes % 10080 == 0 -> plural(minutes / 10080, "week")
        minutes % 1440 == 0 -> plural(minutes / 1440, "day")
        minutes % 60 == 0 -> plural(minutes / 60, "hour")
        else -> "$minutes min"
    }.let { if (minutes == 0) it else "$it before" }
}

private fun plural(n: Int, unit: String) = "$n $unit" + if (n == 1) "" else "s"

/**
 * Event notifications. The calendar provider keeps each due reminder as a CalendarAlerts row and, at its time, sends
 * EVENT_REMINDER to every app that listens (it's how the stock Calendar was told too). This posts a notification for
 * each alert that is due and marks it fired; Snooze and Dismiss come back here.
 */
open class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Snooze and Dismiss arrive only at the unexported ReminderActionReceiver, so no other app can send them
        val internal = this is ReminderActionReceiver
        val pending = goAsync()
        Thread {
            try {
                when (intent.action) {
                    CalendarContract.ACTION_EVENT_REMINDER, Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_MY_PACKAGE_REPLACED -> postDue(context)
                    ACTION_SNOOZE -> if (internal) snooze(context, intent)
                    ACTION_DISMISS -> if (internal) dismiss(context, intent)
                    ACTION_SNOOZED -> if (internal) repost(context, intent)
                }
            } catch (failure: Exception) {
                Log.w(TAG, "reminder ${intent.action} failed", failure)
            } finally {
                pending.finish()
            }
        }.start()
    }

    private data class Alert(
        val id: Long, val eventId: Long, val begin: Long, val end: Long, val title: String, val location: String,
        val allDay: Boolean, val color: Int,
    )

    private fun postDue(context: Context) {
        val now = System.currentTimeMillis()
        val columns = arrayOf(CalendarAlerts._ID, CalendarAlerts.EVENT_ID, CalendarAlerts.BEGIN, CalendarAlerts.END,
            CalendarAlerts.TITLE, CalendarAlerts.EVENT_LOCATION, CalendarAlerts.ALL_DAY, CalendarAlerts.CALENDAR_COLOR,
            CalendarAlerts.EVENT_COLOR)
        val alerts = context.contentResolver.query(
            CalendarAlerts.CONTENT_URI, columns,
            "${CalendarAlerts.STATE} = ? AND ${CalendarAlerts.ALARM_TIME} <= ?",
            arrayOf(CalendarAlerts.STATE_SCHEDULED.toString(), now.toString()), "${CalendarAlerts.ALARM_TIME} ASC",
        )?.use { rows ->
            buildList {
                while (rows.moveToNext()) add(Alert(
                    rows.getLong(0), rows.getLong(1), rows.getLong(2), rows.getLong(3),
                    rows.getString(4).orEmpty().ifBlank { "Untitled event" }, rows.getString(5).orEmpty(),
                    rows.getInt(6) != 0, if (rows.isNull(8) || rows.getInt(8) == 0) rows.getInt(7) else rows.getInt(8),
                ))
            }
        }.orEmpty()
        for (alert in alerts) {
            markState(context, alert.id, CalendarAlerts.STATE_FIRED)
            // The provider stores all-day dates at UTC midnight. Compare against the end in local time.
            val end = if (alert.allDay) {
                java.time.Instant.ofEpochMilli(alert.end).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            } else alert.end
            if (end <= now) continue
            notify(context, alert.eventId, alert.begin, alert.end, alert.title, alert.location, alert.allDay, alert.color, alert.id)
        }
    }

    private fun snooze(context: Context, intent: Intent) {
        val begin = intent.getLongExtra(EXTRA_BEGIN, 0)
        val eventId = intent.getLongExtra(EXTRA_EVENT, 0)
        context.getSystemService(NotificationManager::class.java).cancel(tag(eventId, begin), 0)
        dismissAlert(context, intent)
        val again = Intent(context, ReminderActionReceiver::class.java).setAction(ACTION_SNOOZED).putExtras(intent)
        val at = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L
        val alarms = context.getSystemService(AlarmManager::class.java)
        val operation = PendingIntent.getBroadcast(context, tag(eventId, begin).hashCode(), again,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
    }

    private fun repost(context: Context, intent: Intent) {
        // Not when the event was deleted while snoozed
        val exists = runCatching {
            context.contentResolver.query(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, intent.getLongExtra(EXTRA_EVENT, 0)),
                arrayOf(CalendarContract.Events._ID), "${CalendarContract.Events.DELETED} = 0", null, null,
            )?.use { it.count > 0 } ?: false
        }.getOrDefault(true)
        if (exists) repostNow(context, intent)
    }

    private fun repostNow(context: Context, intent: Intent) = notify(
        context, intent.getLongExtra(EXTRA_EVENT, 0), intent.getLongExtra(EXTRA_BEGIN, 0),
        intent.getLongExtra(EXTRA_END, 0), intent.getStringExtra(EXTRA_TITLE).orEmpty(),
        intent.getStringExtra(EXTRA_LOCATION).orEmpty(), intent.getBooleanExtra(EXTRA_ALL_DAY, false),
        intent.getIntExtra(EXTRA_COLOR, 0), alertId = -1,
    )

    private fun dismiss(context: Context, intent: Intent) {
        context.getSystemService(NotificationManager::class.java)
            .cancel(tag(intent.getLongExtra(EXTRA_EVENT, 0), intent.getLongExtra(EXTRA_BEGIN, 0)), 0)
        dismissAlert(context, intent)
    }

    private fun dismissAlert(context: Context, intent: Intent) {
        val alert = intent.getLongExtra(EXTRA_ALERT, -1)
        if (alert >= 0) markState(context, alert, CalendarAlerts.STATE_DISMISSED)
    }

    private fun markState(context: Context, alertId: Long, state: Int) {
        runCatching {
            context.contentResolver.update(ContentUris.withAppendedId(CalendarAlerts.CONTENT_URI, alertId),
                ContentValues().apply { put(CalendarAlerts.STATE, state) }, null, null)
        }
    }

    companion object {
        private const val TAG = "PlaitCalendar"
        const val CHANNEL = "reminders"
        const val SNOOZE_MINUTES = 10
        private const val ACTION_SNOOZE = "app.plait.calendar.SNOOZE"
        private const val ACTION_SNOOZED = "app.plait.calendar.SNOOZED"
        private const val ACTION_DISMISS = "app.plait.calendar.DISMISS"
        private const val EXTRA_ALERT = "alert"
        private const val EXTRA_EVENT = "event"
        private const val EXTRA_BEGIN = "begin"
        private const val EXTRA_END = "end"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_LOCATION = "location"
        private const val EXTRA_ALL_DAY = "allDay"
        private const val EXTRA_COLOR = "color"

        /** One notification per event occurrence: a second reminder for it replaces the first. */
        private fun tag(eventId: Long, begin: Long) = "event:$eventId:$begin"

        fun createChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL, "Event reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "The reminders you set on events"
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        fun notify(
            context: Context, eventId: Long, begin: Long, end: Long, title: String, location: String,
            allDay: Boolean, color: Int, alertId: Long,
        ) {
            if (context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
            createChannel(context)
            val tag = tag(eventId, begin)
            val code = tag.hashCode()
            val extras = Intent()
                .putExtra(EXTRA_ALERT, alertId).putExtra(EXTRA_EVENT, eventId).putExtra(EXTRA_BEGIN, begin)
                .putExtra(EXTRA_END, end).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_LOCATION, location)
                .putExtra(EXTRA_ALL_DAY, allDay).putExtra(EXTRA_COLOR, color)
            fun action(name: String, request: Int) = PendingIntent.getBroadcast(
                context, code + request,
                Intent(context, ReminderActionReceiver::class.java).setAction(name).putExtras(extras),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // Tapping it opens the calendar on the event's day
            val dayStart = if (allDay) {
                java.time.Instant.ofEpochMilli(begin).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                    .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            } else begin
            val open = PendingIntent.getActivity(
                context, code,
                Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(
                    android.net.Uri.parse("content://${CalendarContract.AUTHORITY}/time"), dayStart))
                    .setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val flags = if (allDay) DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_UTC or DateUtils.FORMAT_SHOW_WEEKDAY
            else DateUtils.FORMAT_SHOW_TIME or (if (DateUtils.isToday(begin)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
            val time = if (allDay) DateUtils.formatDateRange(context, java.util.Formatter(), begin, maxOf(begin, end - 1), flags, "UTC").toString()
            else DateUtils.formatDateRange(context, begin, end, flags)
            val text = listOf(time, location).filter { it.isNotBlank() }.joinToString(" · ")
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(PlaitIcon.Notifications)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_EVENT)
                .setColor(color)
                .setShowWhen(false)
                .setContentIntent(open)
                .setDeleteIntent(action(ACTION_DISMISS, 1))
                .setAutoCancel(true)
                .addAction(Notification.Action.Builder(null, "Snooze $SNOOZE_MINUTES min", action(ACTION_SNOOZE, 2)).build())
                .addAction(Notification.Action.Builder(null, "Dismiss", action(ACTION_DISMISS, 3)).build())
                .build()
            context.getSystemService(NotificationManager::class.java).notify(tag, 0, notification)
        }
    }
}

/** The notification's own actions (Snooze, Dismiss, the snoozed reminder coming back): not exported. */
class ReminderActionReceiver : ReminderReceiver()
