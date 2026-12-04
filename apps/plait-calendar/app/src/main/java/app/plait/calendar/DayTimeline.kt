package app.plait.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** An event's part on one day, in minutes from that day's midnight, and its lane among the events it overlaps. */
data class Placed(val event: CalendarEvent, val start: Int, val end: Int, val lane: Int, val lanes: Int)

private const val MIN_DRAWN_MINUTES = 30

/**
 * Lays out [events] (timed ones) on [day]: an event spanning midnight is cut to the day. Overlapping events form a
 * group; in a group each takes the first free lane (longer events first when they start together), and every event in
 * the group gets the group's lane count, so they share the width side by side. Short events count as at least
 * [MIN_DRAWN_MINUTES] long here, so their labels never run into the next event.
 */
fun layoutDay(events: List<CalendarEvent>, day: LocalDate, zone: ZoneId): List<Placed> {
    val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    data class Span(val event: CalendarEvent, val start: Int, val end: Int) {
        val drawnEnd get() = maxOf(end, start + MIN_DRAWN_MINUTES)
    }
    val spans = events.filter { !it.allDay && it.end > dayStart && it.start < dayEnd }
        .map { e ->
            val s = ((maxOf(e.start, dayStart) - dayStart) / 60_000).toInt()
            val en = ((minOf(e.end, dayEnd) - dayStart) / 60_000).toInt()
            Span(e, s, maxOf(en, s))
        }
        .sortedWith(compareBy<Span> { it.start }.thenByDescending { it.end - it.start })
    val placed = mutableListOf<Placed>()
    var group = mutableListOf<Pair<Span, Int>>()
    var groupEnd = -1
    fun flush() {
        val lanes = (group.maxOfOrNull { it.second } ?: -1) + 1
        group.forEach { (span, lane) -> placed += Placed(span.event, span.start, span.end, lane, lanes) }
        group = mutableListOf()
    }
    val laneEnds = mutableListOf<Int>()
    for (span in spans) {
        if (span.start >= groupEnd) {
            flush()
            laneEnds.clear()
        }
        val lane = laneEnds.indexOfFirst { it <= span.start }.let { if (it >= 0) it else laneEnds.size }
        if (lane == laneEnds.size) laneEnds += span.drawnEnd else laneEnds[lane] = span.drawnEnd
        group += span to lane
        groupEnd = maxOf(groupEnd, span.drawnEnd)
    }
    flush()
    return placed
}

/**
 * The agenda's day: an hour scale over the hours that have events, and each event as a thin bar in its color from its
 * start to its end, its title beside it; overlapping events share the width in lanes.
 */
@Composable
fun DayTimeline(
    events: List<CalendarEvent>,
    day: LocalDate,
    zone: ZoneId,
    names: Map<Long, String>,
    open: (CalendarEvent) -> Unit,
    hourHeight: Dp = 56.dp,
) {
    val placed = layoutDay(events, day, zone)
    if (placed.isEmpty()) return
    val context = LocalContext.current
    val clock = android.text.format.DateFormat.getTimeFormat(context)
    // Compact hour labels that fit the gutter: "8 AM", or "08:00" with a 24-hour clock
    val hourLabel = java.time.format.DateTimeFormatter.ofPattern(
        if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h a", java.util.Locale.getDefault())
    val firstHour = placed.minOf { it.start } / 60
    val lastHour = ((placed.maxOf { maxOf(it.end, it.start + MIN_DRAWN_MINUTES) } + 59) / 60).coerceIn(firstHour + 1, 24)
    val perMinute = hourHeight / 60f
    val gutter = 52.dp
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().height(hourHeight * (lastHour - firstHour)).padding(end = 8.dp)) {
        // Hour scale
        for (hour in firstHour until lastHour) {
            val y = hourHeight * (hour - firstHour)
            Text(
                hourLabel.format(LocalTime.of(hour, 0)),
                Modifier.offset(y = y).width(gutter - 6.dp).padding(start = 8.dp),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1,
            )
            HorizontalDivider(Modifier.offset(x = gutter, y = y).width(maxWidth - gutter), color = colors.outlineVariant.copy(alpha = 0.4f))
        }
        val area = maxWidth - gutter
        placed.forEach { p ->
            val laneWidth = area / p.lanes
            val top = perMinute * (p.start - firstHour * 60)
            val height = perMinute * maxOf(p.end - p.start, MIN_DRAWN_MINUTES)
            val color = Color(p.event.color)
            val time = "${clock.format(java.util.Date(p.event.start))} – ${clock.format(java.util.Date(p.event.end))}"
            Row(
                Modifier.offset(x = gutter + laneWidth * p.lane, y = top).width(laneWidth).height(height)
                    .padding(end = 2.dp, bottom = 1.dp)
                    .clip(MaterialTheme.shapes.small).background(color.copy(alpha = 0.12f))
                    .clickable { open(p.event) }
                    .semantics { contentDescription = "${p.event.title}, $time" },
            ) {
                // The bar: from the event's start to its end
                Box(Modifier.width(4.dp).fillMaxHeight().background(color, MaterialTheme.shapes.extraSmall))
                Column(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(p.event.title, style = MaterialTheme.typography.labelLarge, color = colors.onSurface,
                        maxLines = if (height >= 40.dp) 2 else 1, overflow = TextOverflow.Ellipsis)
                    if (height >= 44.dp) Text(
                        listOfNotNull(time, names[p.event.sourceId].takeIf { p.lanes == 1 }).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
