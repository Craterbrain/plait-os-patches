package app.plait.calendar

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.plait.design.PlaitActionChip
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitFilterChip
import app.plait.design.PlaitSheet
import app.plait.design.PlaitSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Calendar

data class EditorRequest(val date: LocalDate, val event: CalendarEvent? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventEditor(
    request: EditorRequest,
    sources: List<CalendarSource>,
    zone: ZoneId,
    preferredSource: Long,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (EventDraft) -> Unit,
) {
    val event = request.event
    val context = LocalContext.current
    val writableSources = sources.filter { it.writable }
    val defaultSource = writableSources.firstOrNull { it.id == preferredSource }
        ?: writableSources.firstOrNull { it.local }
    var sourceId by rememberSaveable { mutableLongStateOf(event?.sourceId ?: defaultSource?.id ?: -1L) }
    var menu by remember { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf(event?.title.orEmpty()) }
    var location by rememberSaveable { mutableStateOf(event?.location.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(event?.notes.orEmpty()) }
    var first by rememberSaveable { mutableStateOf((event?.firstDay ?: request.date).toString()) }
    var last by rememberSaveable { mutableStateOf((event?.endTime?.toLocalDate()?.takeUnless { event.allDay }
        ?: event?.lastDay ?: request.date).toString()) }
    var startText by rememberSaveable { mutableStateOf((event?.startTime?.toLocalTime()?.takeUnless { event.allDay } ?: LocalTime.of(9, 0)).toString()) }
    var endText by rememberSaveable { mutableStateOf((event?.endTime?.toLocalTime()?.takeUnless { event.allDay } ?: LocalTime.of(10, 0)).toString()) }
    var allDay by rememberSaveable { mutableStateOf(event?.allDay ?: false) }
    var color by rememberSaveable { mutableStateOf(event?.ownColor) }
    // Reminders as "10,60" (saveable); a new timed event starts with one 10 minutes before, an edit with its own
    var reminderText by rememberSaveable { mutableStateOf(if (event == null) DEFAULT_TIMED_REMINDER.toString() else "") }
    var remindersLoaded by rememberSaveable { mutableStateOf(event == null) }
    LaunchedEffect(event?.id) {
        if (event == null || remindersLoaded) return@LaunchedEffect
        val existing = withContext(Dispatchers.IO) {
            runCatching { CalendarStore(context.contentResolver).reminders(event.id) }.getOrDefault(emptyList())
        }
        reminderText = existing.joinToString(",")
        remindersLoaded = true
    }
    val reminders = reminderText.split(',').mapNotNull { it.toIntOrNull() }
    val firstDay = LocalDate.parse(first)
    val lastDay = LocalDate.parse(last)
    val start = LocalTime.parse(startText)
    val end = LocalTime.parse(endText)
    val destination = writableSources.firstOrNull { it.id == sourceId }
    val available = sourceId == -1L || destination != null
    val draft = EventDraft(sourceId, title, location, notes, firstDay, lastDay, start, end, allDay, color, reminders)
    val (startMillis, endMillis) = draft.times(zone)
    val valid = lastDay >= firstDay && endMillis > startMillis
    val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    fun timeLabel(time: LocalTime): String {
        val value = Calendar.getInstance().apply { set(2000, 0, 1, time.hour, time.minute, 0) }
        return DateFormat.getTimeFormat(context).format(value.time)
    }
    fun pickDate(value: LocalDate, change: (LocalDate) -> Unit) {
        DatePickerDialog(context, { _, year, month, day -> change(LocalDate.of(year, month + 1, day)) },
            value.year, value.monthValue - 1, value.dayOfMonth).show()
    }
    fun pickTime(value: LocalTime, change: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, hour, minute -> change(LocalTime.of(hour, minute)) },
            value.hour, value.minute, DateFormat.is24HourFormat(context)).show()
    }

    PlaitSheet(onDismiss = { if (!busy) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(if (event == null) "New event" else "Edit event", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("All day", Modifier.align(androidx.compose.ui.Alignment.CenterVertically))
                PlaitSwitch(allDay, { checked ->
                    allDay = checked
                    // Timed and all-day reminders count from different points: switch to the other kind's default
                    reminderText = if (reminders.isEmpty()) "" else if (checked) "900" else DEFAULT_TIMED_REMINDER.toString()
                    if (checked && end == LocalTime.MIDNIGHT && lastDay > firstDay) last = lastDay.minusDays(1).toString()
                })
            }
            Text("Starts", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaitActionChip(firstDay.format(dateFormat), {
                    pickDate(firstDay) { chosen ->
                        first = chosen.toString()
                        last = lastDay.plusDays(chosen.toEpochDay() - firstDay.toEpochDay()).toString()
                    }
                })
                if (!allDay) PlaitActionChip(timeLabel(start), { pickTime(start) { startText = it.toString() } })
            }
            Text("Ends", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaitActionChip(lastDay.format(dateFormat), { pickDate(lastDay) { last = it.toString() } })
                if (!allDay) PlaitActionChip(timeLabel(end), { pickTime(end) { endText = it.toString() } })
            }
            if (!valid) Text("Choose an end after the start.", color = MaterialTheme.colorScheme.error)
            if (event == null) {
                Text("Calendar", style = MaterialTheme.typography.labelLarge)
                Box {
                    PlaitActionChip(destination?.title ?: if (available) "On this device" else "Choose calendar", { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        if (writableSources.none { it.local }) {
                            DropdownMenuItem(text = { Text("On this device") }, onClick = { sourceId = -1; menu = false })
                        }
                        writableSources.forEach { source ->
                            DropdownMenuItem(text = { Text(source.title) }, onClick = { sourceId = source.id; menu = false })
                        }
                    }
                }
            }
            Text("Color", style = MaterialTheme.typography.labelLarge)
            ColorPicker(color, calendarColor = destination?.color ?: sources.firstOrNull { it.local }?.color ?: 0xff637da8.toInt()) { color = it }
            Text("Notify me", style = MaterialTheme.typography.labelLarge)
            ReminderPicker(reminders, allDay) { reminderText = it.sorted().joinToString(",") }
            OutlinedTextField(location, { location = it }, Modifier.fillMaxWidth(), label = { Text("Location") }, singleLine = true)
            OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Notes") }, maxLines = 4)
            PlaitFilledButton({ onSave(draft) }, Modifier.fillMaxWidth(), enabled = !busy && title.isNotBlank() && valid && available && remindersLoaded) { Text("Save event") }
        }
    }
}

/** The event's color: its calendar's (the first swatch) or one of [EVENT_COLORS]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPicker(selected: Int?, calendarColor: Int, choose: (Int?) -> Unit) {
    val outline = MaterialTheme.colorScheme.onSurface
    @Composable
    fun Swatch(value: Int?, shown: Int, label: String) {
        val on = selected == value
        Box(
            Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .clickable(onClickLabel = label) { choose(value) }
                .semantics { contentDescription = label + if (on) ", selected" else "" },
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            Box(
                Modifier.size(if (on) 34.dp else 30.dp)
                    .then(if (on) Modifier.border(2.dp, outline, androidx.compose.foundation.shape.CircleShape) else Modifier)
                    .padding(if (on) 4.dp else 0.dp)
                    .background(androidx.compose.ui.graphics.Color(shown), androidx.compose.foundation.shape.CircleShape),
            )
        }
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Swatch(null, calendarColor, "Calendar's color")
        EVENT_COLORS.forEach { (name, value) -> Swatch(value, value, name) }
    }
}

/** Reminder times to tick, several at once; one the event already had that isn't offered still shows, ticked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderPicker(selected: List<Int>, allDay: Boolean, change: (List<Int>) -> Unit) {
    val offered = (if (allDay) ALL_DAY_REMINDERS else TIMED_REMINDERS)
    val shown = (offered + selected).distinct().sorted()
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        shown.forEach { minutes ->
            val on = minutes in selected
            PlaitFilterChip(reminderLabel(minutes, allDay), on, { change(if (on) selected - minutes else selected + minutes) })
        }
    }
    if (selected.isEmpty()) Text("No notification", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
