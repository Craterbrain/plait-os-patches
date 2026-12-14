package app.plait.batterylab

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.plait.design.*
import app.plait.design.ButtonKind
import app.plait.design.NoticeCard
import app.plait.design.PlaitActionChip
import app.plait.design.PlaitButton
import app.plait.design.PlaitCard
import app.plait.design.PlaitCheckbox
import app.plait.design.PlaitDialog
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitIcon
import app.plait.design.PlaitNavItem
import app.plait.design.PlaitNavigationBar
import app.plait.design.PlaitSpinner
import app.plait.design.PlaitSwitch
import app.plait.design.PlaitTheme
import app.plait.design.PlaitTonalButton
import app.plait.design.PlaitTopBar
import app.plait.design.SectionLabel
import app.plait.design.StateChip
import app.plait.design.Tone
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        DrainLog.schedule(this)
        setContent { PlaitTheme { LabScreen() } }
    }
}

private enum class Tab(val label: String, val icon: Int) {
    Changes("Changes", PlaitIcon.Tune), Drain("Drain", PlaitIcon.Battery), Rom("For the ROM", PlaitIcon.Tools),
}

/** Whether the broker is there and lets Battery Lab in; follows the broker's Binder and the access answer. */
@Composable
private fun brokerState(): State<Pair<Boolean, Boolean>> {
    val state = remember { mutableStateOf(Broker.running() to Broker.allowed()) }
    DisposableEffect(Unit) {
        val update = { state.value = Broker.running() to Broker.allowed() }
        val received = Shizuku.OnBinderReceivedListener { update() }
        val dead = Shizuku.OnBinderDeadListener { update() }
        val answer = Shizuku.OnRequestPermissionResultListener { _, _ -> update() }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(answer)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(answer)
        }
    }
    return state
}

@Composable
private fun LabScreen() {
    val context = LocalContext.current
    val lab = remember { Lab(context) }
    var tab by rememberSaveable { mutableStateOf(Tab.Changes) }
    val broker by brokerState()
    val (running, allowed) = broker
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(resumed) { if (resumed) refresh++ }

    Scaffold(
        topBar = { PlaitTopBar("Battery Lab", Modifier.statusBarsPadding(), showAppVersion = true) },
        bottomBar = {
            PlaitNavigationBar {
                Tab.entries.forEach { PlaitNavItem(tab == it, { tab = it }, it.icon, it.label) }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!allowed && tab != Tab.Drain) BrokerCard(running)
            when (tab) {
                Tab.Changes -> ChangesTab(lab, allowed, refresh)
                Tab.Drain -> DrainTab(refresh, resumed)
                Tab.Rom -> RomTab(lab, allowed, refresh)
            }
        }
    }
}

@Composable
private fun BrokerCard(running: Boolean) {
    NoticeCard(Tone.Warning, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (running) "Allow Battery Lab in Plait Broker" else "Plait Broker isn't running",
                style = MaterialTheme.typography.titleMedium)
            Text(
                if (running) "The changes here go through the broker. Allowing it switches on what Battery Lab declares; each setting it changes is still asked once."
                else "Without the broker Battery Lab can only open Android's screens and log the drain.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (running) PlaitFilledButton(onClick = { Broker.requestAccess() }) { Text("Allow access") }
        }
    }
}

// ------------------------------------------------------------------------------------------------ Changes

@Composable
private fun ChangesTab(lab: Lab, allowed: Boolean, refresh: Int) {
    val scope = rememberCoroutineScope()
    val shown = remember { TWEAKS.filter { it.how.path in setOf(Path.Now, Path.Gated, Path.Settings) } }
    val states = remember { mutableStateMapOf<String, TweakState>() }
    val busy = remember { mutableStateMapOf<String, Boolean>() }
    var applied by remember { mutableStateOf(lab.applied()) }
    LaunchedEffect(allowed, refresh) {
        applied = lab.applied()
        for (t in shown) states[t.id] = lab.read(t)
    }
    fun switch(t: Tweak, on: Boolean) {
        busy[t.id] = true
        scope.launch {
            states[t.id] = lab.set(t, on)
            // A group (Eco mode) and its members show each other's state
            val members = (t.how as? How.Group)?.members.orEmpty()
            for (other in shown) {
                val group = other.how as? How.Group
                if (other.id in members || group?.members?.contains(t.id) == true) states[other.id] = lab.read(other)
            }
            applied = lab.applied()
            busy[t.id] = false
        }
    }
    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Legend() }
        if (applied.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${applied.size} switched on by Battery Lab", Modifier.weight(1f).padding(start = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PlaitActionChip("Put all back", {
                    TWEAKS.filter { it.id in applied }.forEach { switch(it, false) }
                })
            }
        }
        for (path in listOf(Path.Now, Path.Gated, Path.Settings)) {
            val group = shown.filter { it.how.path == path }
            if (group.isEmpty()) continue
            item { SectionLabel(when (path) {
                Path.Now -> "Switch now"
                Path.Gated -> "Switch now, behind the broker's gate"
                else -> "Flip in Android's Settings"
            }, Modifier.padding(start = 0.dp)) }
            items(group, key = { it.id }) { t ->
                TweakCard(t, states[t.id], busy[t.id] == true, allowed, onSwitch = { switch(t, it) }, lab = lab)
            }
        }
        val notHere = TWEAKS.filter { it.how.path == Path.NotHere }
        item { SectionLabel("Not on PlaitOS") }
        items(notHere, key = { it.id }) { t -> TweakCard(t, null, false, allowed, onSwitch = {}, lab = lab) }
    }
}

@Composable
private fun Legend() {
    var open by rememberSaveable { mutableStateOf(false) }
    PlaitCard(Modifier.fillMaxWidth(), onClick = { open = !open }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("What the labels mean", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                PlaitIcon(if (open) PlaitIcon.ExpandLess else PlaitIcon.ExpandMore, null)
            }
            if (open) {
                Path.entries.forEach { p ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StateChip(p.badge, toneOf(p))
                        Text(p.explain, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "Change one thing at a time and give it a day: the Drain tab splits the log at every change so you can compare. Gains and risks are the dossier's estimates.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun toneOf(p: Path) = when (p) {
    Path.Now -> Tone.Success
    Path.Gated -> Tone.Warning
    Path.Settings -> Tone.Accent
    Path.Rom -> Tone.Neutral
    Path.Kernel -> Tone.Danger
    Path.NotHere -> Tone.Neutral
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Badges(t: Tweak) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StateChip(t.how.path.badge, toneOf(t.how.path))
        if (t.how.path != Path.NotHere) {
            StateChip("${t.gain.label} gain", Tone.Neutral)
            StateChip(t.risk.label, if (t.risk >= Risk.Medium) Tone.Warning else Tone.Neutral)
        }
        StateChip(t.source.label, Tone.Neutral)
    }
}

@Composable
private fun TweakCard(
    t: Tweak,
    state: TweakState?,
    busy: Boolean,
    allowed: Boolean,
    onSwitch: (Boolean) -> Unit,
    lab: Lab,
) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf(false) }
    PlaitCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                when (t.how.path) {
                    Path.Now, Path.Gated -> {
                        if (busy) PlaitSpinner(size = 24.dp)
                        else PlaitSwitch(state?.on == true, if (allowed) onSwitch else null)
                    }
                    else -> Unit
                }
            }
            Badges(t)
            Text(t.why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state?.detail?.let {
                Text("Now: $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state?.error?.let {
                Text("Broker: $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
            val how = t.how
            if (how is How.OpenSettings) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaitTonalButton(onClick = {
                        opened = true
                        try {
                            context.startActivity(how.intent())
                        } catch (_: ActivityNotFoundException) {
                            context.startActivity(how.fallbackIntent())
                        }
                    }) { Text("Open setting") }
                    if (opened) PlaitButton("Mark changed", onClick = {
                        lab.markDone(t)
                        opened = false
                    }, kind = ButtonKind.Text)
                }
            }
            if (how is How.NotHere) {
                Text(how.why, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ Drain

private fun hm(hours: Double): String {
    val m = (hours * 60).toLong()
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

@Composable
private fun DrainTab(refresh: Int, resumed: Boolean) {
    val context = LocalContext.current
    var runs by remember { mutableStateOf(emptyList<Run>()) }
    var now by remember { mutableStateOf<Sample?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh, reload) {
        runs = DrainLog.runs(context)
    }
    // Only while the screen is up: a battery app polling in the background would skew what it measures
    LaunchedEffect(resumed) {
        while (resumed) {
            now = DrainLog.read(context)
            delay(5_000)
        }
    }
    val time = DateFormat.getTimeFormat(context)
    val date = DateFormat.getMediumDateFormat(context)
    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            PlaitCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val s = now
                    Text(if (s != null) "${s.level} %" else "…", style = MaterialTheme.typography.headlineMedium)
                    if (s != null) {
                        Text(
                            if (s.plugged) "Charging" else "On battery · ${String.format(Locale.getDefault(), "%.0f", abs(s.currentUa) / 1000.0)} mA right now (screen on, this app open)",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "A reading every 15 minutes, also when the app is closed (Doze can delay them). The log splits at each change you make here, and at charging.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlaitActionChip("Reading now", {
                            DrainLog.sample(context)
                            reload++
                        })
                        PlaitActionChip("Clear log", { confirmClear = true })
                    }
                }
            }
        }
        item { WakeupsCard() }
        if (runs.isEmpty()) item {
            Text("No runs yet: the first one shows after two readings on battery (about 15 minutes).",
                Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(runs) { run ->
            PlaitCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(run.after?.text ?: "Start of the log", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${date.format(Date(run.start.wall))} ${time.format(Date(run.start.wall))} – ${time.format(Date(run.end.wall))} · ${hm(run.hours)} · ${run.samples.size} readings",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val off = run.screenOff
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Stat("Screen off", off?.let { String.format(Locale.getDefault(), "%.0f mA", it.first) } ?: "–",
                            off?.let { "over ${hm(it.second)}" } ?: "under 15 min off")
                        Stat("Overall", String.format(Locale.getDefault(), "%.0f mA", run.averageMa),
                            String.format(Locale.getDefault(), "%.1f %%/h", run.percentPerHour))
                        Stat("Used", String.format(Locale.getDefault(), "%.0f mAh", run.usedMah), "${run.start.level - run.end.level} %")
                    }
                    if (run.after?.active?.isNotEmpty() == true) {
                        Text("Switched on: " + run.after.active.mapNotNull { id -> TWEAKS.firstOrNull { it.id == id }?.title }.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (confirmClear) PlaitDialog("Clear the drain log?", "Clear", { DrainLog.clear(context); confirmClear = false; reload++ },
        { confirmClear = false }, destructive = true) {
        Text("Every reading and run is deleted. The changes themselves stay as they are.")
    }
}

@Composable
private fun WakeupsCard() {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Result<Wakeups>?>(null) }
    var loading by remember { mutableStateOf(false) }
    val fmt = { v: Double -> String.format(Locale.getDefault(), "%.1f", v) }
    PlaitCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Wakeups since the last charge", style = MaterialTheme.typography.titleMedium)
            Text(
                "What woke the phone from sleep, from Android's battery stats. The dossier's biggest lever is Wi-Fi and modem wake-ups; this shows whether they matter on your phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PlaitActionChip(if (loading) "Reading…" else if (result == null) "Read wakeups" else "Read again", {
                if (!loading) {
                    loading = true
                    scope.launch { result = readWakeups(); loading = false }
                }
            })
            result?.onFailure {
                Text("Couldn't read them: ${it.message}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
            result?.onSuccess { w ->
                val perHour = { n: Long -> if (w.batteryHours > 0) n / w.batteryHours else 0.0 }
                Text("${fmt(w.batteryHours)} h on battery · Wi-Fi woke it ${w.wifiWakes} times (${fmt(perHour(w.wifiWakes))} an hour)",
                    style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Sultan's Wi-Fi wake-lock patch (500 → 100 ms) would save at most ${fmt(w.oobSavedMinutesPerDay)} min awake a day at this rate" +
                        " (about ${String.format(Locale.getDefault(), "%.0f", w.oobSavedMinutesPerDay / 60 * 70)} mAh at a rough 70 mA while awake).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Top wake-up reasons", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                w.reasons.take(8).forEach { e ->
                    Text(
                        "${e.count}× (${fmt(perHour(e.count))}/h) ${e.name}" + if (e.wifi) "  · Wi-Fi" else if (e.modem) "  · modem" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (e.wifi || e.modem) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val wifiLocks = w.kernelLocks.filter { it.wifi }.take(6)
                if (wifiLocks.isNotEmpty()) {
                    Text("Wi-Fi kernel wake locks", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                    wifiLocks.forEach { e ->
                        Text("${e.name}: ${e.count}×, ${String.format(Locale.getDefault(), "%.1f", e.ms / 60_000.0)} min held",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, sub: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------------------------------------ For the ROM

@Composable
private fun RomTab(lab: Lab, allowed: Boolean, refresh: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { TWEAKS.filter { it.how.path == Path.Rom || it.how.path == Path.Kernel } }
    val readings = remember { mutableStateMapOf<String, List<ReadingValue>>() }
    var wanted by remember { mutableStateOf(lab.wanted()) }
    var sending by remember { mutableStateOf(false) }
    LaunchedEffect(allowed, refresh) {
        for (t in items) if (t.how is How.Rom) readings[t.id] = lab.readings(t)
    }
    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            PlaitCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tick what you want in the next build", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "These need init (ROM build) or a rebuilt kernel. Each shows what the phone reads now; a value already at the target needs nothing. Send the list and the changes go into PlaitOS, applied after the OTA's reboot.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PlaitFilledButton(enabled = wanted.isNotEmpty() && !sending, onClick = {
                        sending = true
                        scope.launch {
                            val text = lab.requestList()
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("Battery Lab request", text))
                            context.startActivity(Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                                    .putExtra(Intent.EXTRA_SUBJECT, "Battery Lab: changes for the next PlaitOS build"),
                                "Send the list",
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            sending = false
                        }
                    }) { Text(if (wanted.isEmpty()) "Tick something to send" else "Send ${wanted.size} (also copied)") }
                }
            }
        }
        for (path in listOf(Path.Rom, Path.Kernel)) {
            item { SectionLabel(if (path == Path.Rom) "Next ROM build" else "Kernel build (bigger project)") }
            items(items.filter { it.how.path == path }, key = { it.id }) { t ->
                val want = t.id in wanted
                PlaitCard(Modifier.fillMaxWidth(), onClick = {
                    lab.setWanted(t.id, !want)
                    wanted = lab.wanted()
                }) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            PlaitCheckbox(want, { lab.setWanted(t.id, it); wanted = lab.wanted() })
                        }
                        Badges(t)
                        Text(t.why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        when (val how = t.how) {
                            is How.Rom -> {
                                Text(how.change, style = MaterialTheme.typography.bodySmall)
                                readings[t.id]?.forEach { v ->
                                    val atTarget = v.value != null && v.value.equals(v.reading.target, ignoreCase = true)
                                    Text(
                                        "${v.reading.label}: " + when {
                                            v.value != null -> "now ${v.value}" + (v.reading.stock?.let { " · stock $it" } ?: "") + " · target ${v.reading.target}" + if (atTarget) " ✓ already" else ""
                                            !allowed -> "allow the broker to read it"
                                            else -> "can't read it here (${v.error})"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (atTarget) PlaitTheme.extras.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            is How.Kernel -> Text(how.change, style = MaterialTheme.typography.bodySmall)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}
