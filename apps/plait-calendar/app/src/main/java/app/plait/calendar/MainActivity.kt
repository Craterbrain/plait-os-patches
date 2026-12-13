package app.plait.calendar

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.WRITE_CALENDAR
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.plait.design.*
import app.plait.design.ButtonKind
import app.plait.design.ListRow
import app.plait.design.PlaitActionChip
import app.plait.design.PlaitActionTile
import app.plait.design.PlaitAppBar
import app.plait.design.PlaitButton
import app.plait.design.PlaitCard
import app.plait.design.PlaitDialog
import app.plait.design.PlaitFab
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitIcon
import app.plait.design.PlaitIconButton
import app.plait.design.PlaitMessageDialog
import app.plait.design.PlaitNavItem
import app.plait.design.PlaitNavigationBar
import app.plait.design.PlaitProgressBar
import app.plait.design.PlaitSwitch
import app.plait.design.PlaitTextButton
import app.plait.design.PlaitTheme
import app.plait.design.PlaitTonalButton
import app.plait.design.SectionLabel
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow
import app.plait.design.SwitchRow
import app.plait.design.TonalTile
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var readable by mutableStateOf(false)
    private var writable by mutableStateOf(false)
    private var generation by mutableIntStateOf(0)
    private var observing = false
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { generation++ }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
    }
    /** What the account picker led to (sync switched on, or why the account can't sync calendars). */
    private var accountMessage by mutableStateOf<String?>(null)
    private val chooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        accountMessage = runCatching { CalendarAccounts.picked(this, result.data) }
            .getOrElse { "Calendar sync couldn't be switched on for that account." }
        refresh()
    }

    /** A date another app asked to show (content://com.android.calendar/time/<ms>), with a count so a repeat shows it again. */
    private var shown by mutableStateOf<Pair<LocalDate, Int>?>(null)

    private fun showRequested(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        if (uri.authority != CalendarContract.AUTHORITY || uri.pathSegments.firstOrNull() != "time") return
        val millis = uri.lastPathSegment?.toLongOrNull() ?: return
        val day = java.time.Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
        shown = day to ((shown?.second ?: 0) + 1)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showRequested(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) showRequested(intent)
        ReminderReceiver.createChannel(this)
        // Calendar access may already be granted (from before reminders existed): then ask for notifications on their own
        if (checkSelfPermission(READ_CALENDAR) == PERMISSION_GRANTED && checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED &&
            !getSharedPreferences("calendar", 0).getBoolean("askedNotifications", false)) {
            getSharedPreferences("calendar", 0).edit().putBoolean("askedNotifications", true).apply()
            permissions.launch(arrayOf(POST_NOTIFICATIONS))
        }
        val store = CalendarStore(contentResolver)
        setContent {
            PlaitTheme {
                CalendarScreen(store, readable, writable, generation,
                    requestAccess = { permissions.launch(arrayOf(READ_CALENDAR, WRITE_CALENDAR, POST_NOTIFICATIONS)) },
                    chooseAccount = { chooser.launch(CalendarAccounts.chooseIntent()) },
                    addAccount = { startActivity(CalendarAccounts.addIntent()) },
                    accountSettings = { startActivity(Intent(Settings.ACTION_SYNC_SETTINGS)) },
                    accountMessage = accountMessage,
                    dismissAccountMessage = { accountMessage = null },
                    refresh = ::refresh,
                    shown = shown)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        if (observing) contentResolver.unregisterContentObserver(observer)
        observing = false
        super.onStop()
    }

    private fun refresh() {
        readable = checkSelfPermission(READ_CALENDAR) == PERMISSION_GRANTED
        writable = checkSelfPermission(WRITE_CALENDAR) == PERMISSION_GRANTED
        if (readable && !observing) {
            contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
            observing = true
        }
        generation++
    }
}

private enum class CalendarView(val label: String, val icon: Int) {
    MONTH("Month", PlaitIcon.Calendar), WEEK("Week", PlaitIcon.ViewWeek), AGENDA("Agenda", PlaitIcon.ViewAgenda)
}

private data class CalendarData(val sources: List<CalendarSource>, val events: List<CalendarEvent>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarScreen(
    store: CalendarStore,
    readable: Boolean,
    writable: Boolean,
    generation: Int,
    requestAccess: () -> Unit,
    chooseAccount: () -> Unit,
    addAccount: () -> Unit,
    accountSettings: () -> Unit,
    accountMessage: String?,
    dismissAccountMessage: () -> Unit,
    refresh: () -> Unit,
    shown: Pair<LocalDate, Int>?,
) {
    val context = LocalContext.current
    val hasGoogleSync = remember(generation) { CalendarAccounts.googleSyncAvailable() }
    val accounts = remember(generation) { runCatching { CalendarAccounts.list(context) }.getOrDefault(emptyList()) }
    val preferences = remember { context.getSharedPreferences("calendar", 0) }
    val locale = Locale.getDefault()
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    var dateString by rememberSaveable { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(dateString)
    val chooseDate: (LocalDate) -> Unit = { dateString = it.toString() }
    var view by rememberSaveable { mutableStateOf(CalendarView.MONTH) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var addingAccount by rememberSaveable { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(preferences.getStringSet("hidden", emptySet()).orEmpty().toSet()) }
    var detail by remember { mutableStateOf<CalendarEvent?>(null) }
    var editor by remember { mutableStateOf<EditorRequest?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<CalendarData?>(null) }
    val scope = rememberCoroutineScope()
    val weekStart = WeekFields.of(locale).firstDayOfWeek
    val month = date.withDayOfMonth(1)
    val first = month.minusDays(Math.floorMod(month.dayOfWeek.value - weekStart.value, 7).toLong())
    val week = date.minusDays(Math.floorMod(date.dayOfWeek.value - weekStart.value, 7).toLong())
    val from = when (view) {
        CalendarView.MONTH -> first
        CalendarView.WEEK -> week
        CalendarView.AGENDA -> date
    }
    val until = from.plusDays(when (view) {
        CalendarView.MONTH -> 42
        CalendarView.WEEK -> 7
        CalendarView.AGENDA -> 30
    })
    LaunchedEffect(readable, generation, from, until, zone) {
        if (!readable) {
            data = null
            return@LaunchedEffect
        }
        loadError = false
        try {
            data = withContext(Dispatchers.IO) { CalendarData(store.sources(), store.events(from, until, zone)) }
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            loadError = true
        }
    }
    val events = data?.events.orEmpty().filter { it.sourceId.toString() !in hidden }
    val sources = data?.sources.orEmpty()
    val names = sources.associate { it.id to it.title }
    val days = when (view) {
        // The whole month, like the week: every day with events, and the selected day even when it has none
        CalendarView.MONTH -> List(month.lengthOfMonth()) { month.plusDays(it.toLong()) }
            .filter { day -> day == date || events.any { it.occursOn(day) } }
        CalendarView.WEEK -> List(7) { week.plusDays(it.toLong()) }
            .filter { day -> day == date || events.any { it.occursOn(day) } }
        CalendarView.AGENDA -> List(30) { date.plusDays(it.toLong()) }
            .filter { day -> day == date || events.any { it.occursOn(day) } }
    }
    // Tapping a day in the grid (or Today) scrolls the list to that day and flashes it twice
    val listState = rememberLazyListState()
    var jumpTo by remember { mutableStateOf<LocalDate?>(null) }
    var jumpToken by remember { mutableIntStateOf(0) }
    val flash = remember { Animatable(0f) }
    var flashing by remember { mutableStateOf<LocalDate?>(null) }
    // Week and agenda days fold to one line: the selected day starts open, the rest closed; a tap on a heading flips it
    var folded by remember { mutableStateOf(mapOf<LocalDate, Boolean>()) }
    fun isOpen(day: LocalDate) = folded[day]?.not() ?: (day == date)
    val pick: (LocalDate) -> Unit = { day ->
        folded = folded + (day to false)
        chooseDate(day)
        jumpTo = day
        jumpToken++
    }
    LaunchedEffect(jumpToken, days, data == null) {
        val target = jumpTo ?: return@LaunchedEffect
        val position = days.indexOf(target)
        if (data == null || position < 0) return@LaunchedEffect // waits for the month around it to load
        jumpTo = null
        // Before the days: the period card (with the grid in month and week); each day is a label and a card
        listState.animateScrollToItem(1 + 2 * position)
        flashing = target
        repeat(2) {
            flash.animateTo(1f, tween(220))
            flash.animateTo(0f, tween(380))
        }
        flashing = null
    }
    // Another app asked to show a date (a launcher's date tap): leave settings and jump to it like a grid tap
    LaunchedEffect(shown) {
        val (day, _) = shown ?: return@LaunchedEffect
        settings = false
        pick(day)
    }
    fun shift(direction: Long) = chooseDate(when (view) {
        CalendarView.MONTH -> date.plusMonths(direction)
        CalendarView.WEEK -> date.plusWeeks(direction)
        CalendarView.AGENDA -> date.plusDays(30 * direction)
    })
    fun mutate(message: String, action: () -> Unit, success: () -> Unit) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                success()
                refresh()
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                error = message
            } finally {
                busy = false
            }
        }
    }

    BackHandler(settings) { settings = false }
    Scaffold(
        topBar = {
            PlaitAppBar(
                if (settings) "Settings" else "Calendar", root = !settings,
                onBack = if (settings) ({ settings = false }) else null,
                actions = {
                    if (!settings) {
                        if (readable && !loadError) PlaitActionTile(PlaitIcon.Today, "Today", { pick(today) })
                        PlaitActionTile(PlaitIcon.Settings, "Settings", { settings = true })
                    }
                },
            )
        },
        // The views are the app's sections: the Plait bottom bar, like the other Plait apps
        bottomBar = {
            if (!settings && readable && !loadError) PlaitNavigationBar {
                CalendarView.entries.forEach { mode -> PlaitNavItem(mode == view, { view = mode }, mode.icon, mode.label) }
            }
        },
        floatingActionButton = {
            if (!settings && readable && !loadError && data != null) {
                PlaitFab(PlaitIcon.Add, {
                    if (writable) editor = EditorRequest(date) else requestAccess()
                }, text = "New event")
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (settings) 16.dp else 88.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (settings) {
                item { SectionLabel("Accounts") }
                if (accounts.isNotEmpty()) item {
                    SettingsGroup(sidePadding = 0.dp) {
                        accounts.forEach { entry ->
                            row {
                                SettingsRow(
                                    entry.account.name, subtitle = entry.kind, icon = PlaitIcon.Person, chevron = false,
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (entry.account.type == CalendarAccounts.DAVX5) PlaitActionChip("Calendars", {
                                                context.tryStart(CalendarAccounts.davx5Accounts()) { error = "DAVx⁵ couldn't be opened." }
                                            })
                                            else if (entry.syncing) PlaitActionChip("Sync now", {
                                                runCatching { CalendarAccounts.syncNow(entry.account) }
                                                    .onFailure { error = "Android could not start a sync." }
                                            })
                                            PlaitSwitch(entry.syncing, { on ->
                                                runCatching { CalendarAccounts.setSyncing(context, entry.account, on) }
                                                    .onFailure { error = "Calendar sync couldn't be changed for this account." }
                                                refresh()
                                            })
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    CalendarCard {
                        Text(if (accounts.isEmpty()) "Show calendars from your accounts" else "Another account",
                            style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Google, iCloud, Nextcloud, Fastmail or any CalDAV calendar, or an account already on this phone.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        PlaitFilledButton({ addingAccount = true }) { Text("Add account") }
                        PlaitButton("Android sync settings", onClick = {
                            runCatching(accountSettings).onFailure { error = "Android could not open account settings." }
                        }, kind = ButtonKind.Text)
                    }
                }
                if (sources.isNotEmpty()) {
                    item { SectionLabel("Visible calendars") }
                    item {
                        SettingsGroup {
                            sources.forEach { source ->
                                row {
                                    SwitchRow(title = source.title, icon = PlaitIcon.Calendar, checked = source.id.toString() !in hidden,
                                        onCheckedChange = { checked ->
                                            val id = source.id.toString()
                                            hidden = if (checked) hidden - id else hidden + id
                                            preferences.edit().putStringSet("hidden", hidden).apply()
                                        })
                                }
                            }
                        }
                    }
                }
            } else if (!readable) {
                item {
                    CalendarCard {
                        Text("Allow calendar access", style = MaterialTheme.typography.titleMedium)
                        Text("Calendar needs permission to display and save your events.")
                        PlaitFilledButton(requestAccess) { Text("Allow access") }
                    }
                }
            } else if (loadError) {
                item {
                    CalendarCard {
                        Text("Calendar storage could not be loaded.")
                        PlaitTonalButton(refresh) { Text("Try again") }
                    }
                }
            } else {
                item {
                    CalendarCard(padding = 8.dp) {
                        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val period = if (view == CalendarView.MONTH) {
                                date.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
                            } else {
                                val format = DateTimeFormatter.ofPattern("MMM d", locale)
                                "${from.format(format)} – ${until.minusDays(1).format(format)}"
                            }
                            Text(period,
                                Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            CalendarIconButton(PlaitIcon.Back, "Previous ${view.label.lowercase()}") { shift(-1) }
                            CalendarIconButton(PlaitIcon.Forward, "Next ${view.label.lowercase()}") { shift(1) }
                        }
                        when (view) {
                            CalendarView.MONTH -> {
                                val offset = (month.toEpochDay() - first.toEpochDay()).toInt()
                                val rows = (month.lengthOfMonth() + offset + 6) / 7
                                DateGrid(first, rows, month, date, today, events, pick)
                            }
                            CalendarView.WEEK -> DateGrid(week, 1, null, date, today, events, pick)
                            CalendarView.AGENDA -> Unit
                        }
                    }
                }
                if (data == null) item { PlaitProgressBar(null) }
                else days.forEach { day ->
                    val onDay = events.filter { it.occursOn(day) }.sortedWith(
                        compareByDescending<CalendarEvent> { it.allDay }.thenBy { it.start })
                    val foldable = view != CalendarView.MONTH && onDay.isNotEmpty()
                    val open = !foldable || isOpen(day)
                    item(key = "label:$day") {
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).flashOver(flashing == day, flash.value)
                                .then(if (foldable) Modifier.clickable(onClickLabel = if (open) "Collapse" else "Expand") {
                                    folded = folded + (day to open)
                                } else Modifier),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SectionLabel(day.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", locale)), Modifier.weight(1f))
                            if (foldable) PlaitIcon(if (open) PlaitIcon.ExpandLess else PlaitIcon.ExpandMore,
                                null, Modifier.padding(end = 16.dp, top = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item(key = "day:$day") {
                        Box(Modifier.clip(MaterialTheme.shapes.large).flashOver(flashing == day, flash.value)) {
                        // Agenda: all-day events as rows, the rest on the day's timeline (bars from start to end)
                        // Week and agenda: all-day events as rows, the rest on the day's timeline (bars from start to end)
                        val timeline = view != CalendarView.MONTH
                        val rows = if (timeline) onDay.filter { it.allDay } else onDay
                        val timed = if (timeline) onDay.filter { !it.allDay } else emptyList()
                        if (onDay.isEmpty()) CalendarCard { Text("No events", style = MaterialTheme.typography.bodyMedium) }
                        else if (!open) FoldedDay(onDay, context) { folded = folded + (day to false) }
                        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (rows.isNotEmpty()) SettingsGroup(sidePadding = 0.dp) {
                            rows.forEach { event ->
                                val time = if (event.allDay) "All day" else {
                                    val clock = android.text.format.DateFormat.getTimeFormat(context)
                                    val start = if (day == event.firstDay) clock.format(java.util.Date(event.start)) else "Continues"
                                    val end = if (day == event.lastDay) clock.format(java.util.Date(event.end)) else ""
                                    if (end.isBlank()) start else "$start – $end"
                                }
                                row {
                                    ListRow(
                                        title = event.title,
                                        subtitle = listOfNotNull(time, names[event.sourceId], event.location.takeIf(String::isNotBlank)).joinToString(" · "),
                                        onClick = { detail = event },
                                        lead = {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Box(Modifier.width(4.dp).height(40.dp)
                                                    .background(androidx.compose.ui.graphics.Color(event.color), MaterialTheme.shapes.extraSmall))
                                                TonalTile(if (event.allDay) PlaitIcon.Calendar else PlaitIcon.Clock)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (timed.isNotEmpty()) PlaitCard(Modifier.fillMaxWidth()) {
                            Box(Modifier.padding(vertical = 10.dp)) {
                                DayTimeline(timed, day, zone, names, open = { detail = it })
                            }
                        }
                        }
                        }
                    }
                }
            }
        }
    }

    detail?.let { event ->
        val canEdit = writable && !event.series && sources.any { it.id == event.sourceId && it.writable }
        PlaitDialog(title = event.title, onDismissRequest = { detail = null },
            confirmButton = {
                if (canEdit) PlaitTextButton("Edit", { detail = null; editor = EditorRequest(event.firstDay, event) })
                else PlaitTextButton("Close", { detail = null })
            },
            dismissButton = if (canEdit) ({ PlaitTextButton("Delete", { deleting = true }, destructive = true) }) else null) {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val formatter = if (event.allDay) DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                        else DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                    Text(if (event.allDay && event.firstDay == event.lastDay) event.firstDay.format(formatter)
                        else if (event.allDay) "${event.firstDay.format(formatter)} – ${event.lastDay.format(formatter)}"
                        else "${event.startTime.format(formatter)} – ${event.endTime.format(formatter)}")
                    names[event.sourceId]?.let { Text(it) }
                    if (event.location.isNotBlank()) Text(event.location)
                    if (event.notes.isNotBlank()) Text(event.notes)
                    if (event.series) Text("Repeating event")
                    val reminders by produceState(emptyList<Int>(), event.id) {
                        value = withContext(Dispatchers.IO) { runCatching { store.reminders(event.id) }.getOrDefault(emptyList()) }
                    }
                    if (reminders.isNotEmpty()) Text("Notify: " + reminders.joinToString(", ") { reminderLabel(it, event.allDay) })
                }
        }
        if (deleting) PlaitDialog(title = "Delete event?", onDismissRequest = { if (!busy) deleting = false },
            confirmButton = {
                PlaitTextButton("Delete", {
                    mutate("The event could not be deleted.", { store.delete(event) }) { detail = null; deleting = false }
                }, enabled = !busy, destructive = true)
            },
            dismissButton = { PlaitTextButton("Cancel", { deleting = false }, enabled = !busy) }) { Text(event.title) }
    }

    editor?.let { request ->
        EventEditor(request, sources, zone, preferences.getLong("defaultSource", -1), busy, onDismiss = { editor = null }) { draft ->
            mutate("The event could not be saved.", { store.save(request.event, draft, zone) }) {
                if (request.event == null) {
                    preferences.edit().putLong("defaultSource", draft.sourceId).apply()
                }
                chooseDate(draft.firstDay)
                editor = null
            }
        }
    }
    error?.let { message ->
        PlaitMessageDialog(message, { error = null }, button = "Close")
    }
    if (addingAccount) AddAccountSheet(
        onDismiss = { addingAccount = false },
        chooseExisting = { runCatching(chooseAccount).onFailure { error = "Android could not open the account picker." } },
        addOtherType = { runCatching(addAccount).onFailure { error = "Android could not open Add account." } },
        fail = { addingAccount = false; error = it },
    )
    accountMessage?.let { message ->
        PlaitMessageDialog(message, dismissAccountMessage, title = "Accounts")
    }
}

/** A closed day: its events as colored dots and how many there are, between which hours; a tap opens it. */
@Composable
private fun FoldedDay(events: List<CalendarEvent>, context: android.content.Context, open: () -> Unit) {
    val clock = android.text.format.DateFormat.getTimeFormat(context)
    val timed = events.filter { !it.allDay }
    val allDay = events.size - timed.size
    val summary = listOfNotNull(
        if (events.size == 1) "1 event" else "${events.size} events",
        timed.takeIf { it.isNotEmpty() }?.let {
            "${clock.format(java.util.Date(it.minOf { e -> e.start }))} – ${clock.format(java.util.Date(it.maxOf { e -> e.end }))}"
        },
        if (allDay > 0) "$allDay all day" else null,
    ).joinToString(" · ")
    PlaitCard(Modifier.fillMaxWidth(), onClick = open) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                events.take(8).forEach { e ->
                    Box(Modifier.size(8.dp).background(androidx.compose.ui.graphics.Color(e.color), androidx.compose.foundation.shape.CircleShape))
                }
            }
            Text(summary, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** The jump highlight: a tint of the accent drawn over the day's heading and events, [level] 0..1. */
@Composable
private fun Modifier.flashOver(on: Boolean, level: Float): Modifier {
    val color = MaterialTheme.colorScheme.primary
    return if (!on) this else this.drawWithContent {
        drawContent()
        drawRect(color.copy(alpha = 0.45f * level))
    }
}

@Composable
private fun CalendarCard(
    padding: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    PlaitCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun CalendarIconButton(icon: Int, label: String, action: () -> Unit) {
    PlaitIconButton(icon, label, action)
}

@Composable
private fun DateGrid(
    first: LocalDate,
    rowCount: Int,
    month: LocalDate?,
    selection: LocalDate,
    today: LocalDate,
    events: List<CalendarEvent>,
    choose: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val locale = Locale.getDefault()
    val dateLabel = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
    Row {
        repeat(7) { column ->
            Text(first.plusDays(column.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, locale),
                Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1,
                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
    repeat(rowCount) { row ->
        Row {
            repeat(7) { column ->
                val day = first.plusDays((row * 7L) + column)
                val onDay = events.filter { it.occursOn(day) }
                    .sortedWith(compareByDescending<CalendarEvent> { it.allDay }.thenBy { it.start })
                val count = onDay.size
                val active = day == selection
                val tint = when {
                    active -> colors.primaryContainer
                    day == today -> colors.primary.copy(alpha = 0.12f)
                    else -> colors.surfaceContainer
                }
                val foreground = when {
                    active -> colors.onPrimaryContainer
                    day == today -> colors.primary
                    month != null && day.month != month.month -> colors.onSurfaceVariant
                    else -> colors.onSurface
                }
                Column(
                    Modifier.weight(1f).heightIn(min = 54.dp).clip(MaterialTheme.shapes.medium)
                        .background(tint).semantics(mergeDescendants = true) {
                            selected = active
                            contentDescription = buildString {
                                append(day.format(dateLabel))
                                if (day == today) append(", today")
                                if (count > 0) append(if (count == 1) ", 1 event" else ", $count events")
                            }
                        }.clickable(role = Role.Button) { choose(day) },
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(day.dayOfMonth.toString(), color = foreground, style = MaterialTheme.typography.bodyMedium)
                    // A dot per event in its color, in the day's order: up to two rows of five, then a "+"
                    val shown = if (count > 10) onDay.take(9) else onDay
                    Column(Modifier.heightIn(min = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        shown.chunked(5).forEachIndexed { rowIndex, rowEvents ->
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                rowEvents.forEach { e ->
                                    Box(Modifier.size(5.dp).background(androidx.compose.ui.graphics.Color(e.color), androidx.compose.foundation.shape.CircleShape))
                                }
                                // More than ten: a small plus after the ninth dot
                                if (count > 10 && rowIndex == 1) androidx.compose.foundation.Canvas(Modifier.size(5.dp)) {
                                    val w = 1.2.dp.toPx()
                                    drawLine(foreground, androidx.compose.ui.geometry.Offset(0f, size.height / 2),
                                        androidx.compose.ui.geometry.Offset(size.width, size.height / 2), w)
                                    drawLine(foreground, androidx.compose.ui.geometry.Offset(size.width / 2, 0f),
                                        androidx.compose.ui.geometry.Offset(size.width / 2, size.height), w)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
