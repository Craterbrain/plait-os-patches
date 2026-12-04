package app.plait.calendar

import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

data class CalendarSource(val id: Long, val title: String, val writable: Boolean, val local: Boolean, val color: Int = 0)

/**
 * Event colors to pick from. Set directly on the event (Events.EVENT_COLOR): the accounts here have no color table to
 * pick keys from (DAVx⁵ fills none), so a color is kept on this phone; null means the calendar's own color.
 */
val EVENT_COLORS: List<Pair<String, Int>> = listOf(
    "Tomato" to 0xffd50000.toInt(), "Tangerine" to 0xfff4511e.toInt(), "Banana" to 0xfff6bf26.toInt(),
    "Basil" to 0xff0b8043.toInt(), "Sage" to 0xff33b679.toInt(), "Peacock" to 0xff039be5.toInt(),
    "Blueberry" to 0xff3f51b5.toInt(), "Lavender" to 0xff7986cb.toInt(), "Grape" to 0xff8e24aa.toInt(),
    "Graphite" to 0xff616161.toInt(),
)

data class CalendarEvent(
    val id: Long,
    val sourceId: Long,
    val title: String,
    val location: String,
    val notes: String,
    val start: Long,
    val end: Long,
    val allDay: Boolean,
    val series: Boolean,
    val zone: ZoneId,
    /** What it's drawn in: its own color, else its calendar's (Instances.DISPLAY_COLOR). */
    val color: Int = 0,
    /** Its own color, when one was set (Events.EVENT_COLOR). */
    val ownColor: Int? = null,
) {
    private val displayZone get() = if (allDay) ZoneOffset.UTC else zone
    val startTime get() = Instant.ofEpochMilli(start).atZone(displayZone)
    val endTime get() = Instant.ofEpochMilli(end).atZone(displayZone)
    val firstDay get() = startTime.toLocalDate()
    val lastDay get() = Instant.ofEpochMilli(maxOf(start, end - 1)).atZone(displayZone).toLocalDate()
    fun occursOn(date: LocalDate) = date in firstDay..lastDay
}

data class EventDraft(
    val sourceId: Long,
    val title: String,
    val location: String,
    val notes: String,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val allDay: Boolean,
    /** The event's own color; null for its calendar's color. */
    val color: Int? = null,
    /** Notifications, in minutes before the start (all-day events: before midnight at the start of the day). */
    val reminders: List<Int> = emptyList(),
) {
    fun times(zone: ZoneId): Pair<Long, Long> {
        if (allDay) return firstDay.millis(ZoneOffset.UTC) to lastDay.plusDays(1).millis(ZoneOffset.UTC)
        return firstDay.atTime(start).atZone(zone).toInstant().toEpochMilli() to
            lastDay.atTime(end).atZone(zone).toInstant().toEpochMilli()
    }
}

fun LocalDate.millis(zone: ZoneId) = atStartOfDay(zone).toInstant().toEpochMilli()

class CalendarStore(private val resolver: ContentResolver) {
    private val account = "app.plait.calendar"

    fun sources(): List<CalendarSource> {
        val columns = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.CALENDAR_ACCESS_LEVEL, Calendars.ACCOUNT_TYPE, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_COLOR)
        return resolver.query(Calendars.CONTENT_URI, columns, null, null, Calendars.CALENDAR_DISPLAY_NAME)?.use { rows ->
            buildList {
                while (rows.moveToNext()) add(CalendarSource(
                    rows.getLong(0), rows.getString(1).orEmpty().ifBlank { "Calendar" },
                    rows.getInt(2) >= Calendars.CAL_ACCESS_CONTRIBUTOR,
                    rows.getString(3) == CalendarContract.ACCOUNT_TYPE_LOCAL && rows.getString(4) == account,
                    rows.getInt(5),
                ))
            }
        } ?: error("Calendar storage unavailable")
    }

    fun localCalendar(): Long {
        sources().firstOrNull { it.local }?.let { return it.id }
        val uri = Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, account)
            .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, account)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, "personal")
            put(Calendars.CALENDAR_DISPLAY_NAME, "On this device")
            put(Calendars.CALENDAR_COLOR, 0xff637da8.toInt())
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.OWNER_ACCOUNT, account)
            put(Calendars.CALENDAR_TIME_ZONE, ZoneId.systemDefault().id)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
        }
        return ContentUris.parseId(checkNotNull(resolver.insert(uri, values)))
    }

    fun events(from: LocalDate, until: LocalDate, zone: ZoneId): List<CalendarEvent> {
        val uri = Instances.CONTENT_URI.buildUpon().apply {
            // Pad for UTC all-day events around the edges of the local date range.
            ContentUris.appendId(this, from.minusDays(1).millis(zone))
            ContentUris.appendId(this, until.plusDays(1).millis(zone))
        }.build()
        val columns = arrayOf(Instances.EVENT_ID, Events.CALENDAR_ID, Events.TITLE, Events.EVENT_LOCATION,
            Events.DESCRIPTION, Instances.BEGIN, Instances.END, Events.ALL_DAY, Events.RRULE,
            Events.RDATE, Events.ORIGINAL_ID, Events.ORIGINAL_SYNC_ID, Instances.DISPLAY_COLOR, Events.EVENT_COLOR)
        return resolver.query(uri, columns, "${Events.STATUS} != ? OR ${Events.STATUS} IS NULL",
            arrayOf(Events.STATUS_CANCELED.toString()), "${Instances.BEGIN} ASC")?.use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val id = rows.getLong(0)
                    add(CalendarEvent(
                        id, rows.getLong(1), rows.getString(2).orEmpty().ifBlank { "Untitled event" },
                        rows.getString(3).orEmpty(), rows.getString(4).orEmpty(), rows.getLong(5),
                        rows.getLong(6), rows.getInt(7) != 0, (8..11).any { !rows.isNull(it) },
                        zone, rows.getInt(12), if (rows.isNull(13)) null else rows.getInt(13),
                    ))
                }
            }
        } ?: error("Calendar storage unavailable")
    }

    fun save(event: CalendarEvent?, draft: EventDraft, zone: ZoneId) {
        val (start, end) = draft.times(zone)
        require(end > start)
        val values = ContentValues().apply {
            put(Events.TITLE, draft.title.trim())
            put(Events.EVENT_LOCATION, draft.location.trim())
            put(Events.DESCRIPTION, draft.notes.trim())
            put(Events.DTSTART, start)
            put(Events.DTEND, end)
            put(Events.EVENT_TIMEZONE, if (draft.allDay) "UTC" else zone.id)
            put(Events.EVENT_END_TIMEZONE, if (draft.allDay) "UTC" else zone.id)
            put(Events.ALL_DAY, if (draft.allDay) 1 else 0)
            if (draft.color != null) put(Events.EVENT_COLOR, draft.color) else if (event != null) putNull(Events.EVENT_COLOR)
        }
        values.put(Events.HAS_ALARM, if (draft.reminders.isEmpty()) 0 else 1)
        val operations = arrayListOf<ContentProviderOperation>()
        val reminders = draft.reminders.distinct().sorted()
        if (event == null) {
            values.put(Events.CALENDAR_ID, if (draft.sourceId == -1L) localCalendar() else draft.sourceId)
            operations += ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build()
            reminders.forEach { minutes ->
                operations += ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                    .withValueBackReference(Reminders.EVENT_ID, 0)
                    .withValue(Reminders.MINUTES, minutes).withValue(Reminders.METHOD, Reminders.METHOD_ALERT).build()
            }
        } else {
            require(!event.series && event.sourceId == draft.sourceId)
            operations += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Events.CONTENT_URI, event.id))
                .withValues(values).withExpectedCount(1).build()
            // Only the notification reminders are replaced; email or SMS ones a server set stay
            operations += ContentProviderOperation.newDelete(Reminders.CONTENT_URI)
                .withSelection("${Reminders.EVENT_ID} = ? AND ${Reminders.METHOD} IN (?, ?)",
                    arrayOf(event.id.toString(), Reminders.METHOD_ALERT.toString(), Reminders.METHOD_DEFAULT.toString()))
                .build()
            reminders.forEach { minutes ->
                operations += ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                    .withValue(Reminders.EVENT_ID, event.id)
                    .withValue(Reminders.MINUTES, minutes).withValue(Reminders.METHOD, Reminders.METHOD_ALERT).build()
            }
        }
        resolver.applyBatch(CalendarContract.AUTHORITY, operations)
    }

    /** The event's notification reminders, in minutes before it starts. */
    fun reminders(eventId: Long): List<Int> = resolver.query(
        Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES),
        "${Reminders.EVENT_ID} = ? AND ${Reminders.METHOD} IN (?, ?)",
        arrayOf(eventId.toString(), Reminders.METHOD_ALERT.toString(), Reminders.METHOD_DEFAULT.toString()), null,
    )?.use { rows ->
        buildList { while (rows.moveToNext()) add(rows.getInt(0).let { if (it == Reminders.MINUTES_DEFAULT) 10 else it }) }
    }.orEmpty().distinct().sorted()

    fun delete(event: CalendarEvent) {
        require(!event.series)
        check(resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, event.id), null, null) == 1)
    }
}
