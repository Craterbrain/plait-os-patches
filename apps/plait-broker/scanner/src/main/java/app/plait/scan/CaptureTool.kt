package app.plait.scan

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.plait.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where the user is in the capture pages; kept, so a look at another tool or tab comes back to the same place. */
object CaptureUi {
    var view by mutableIntStateOf(0)
    var filter by mutableStateOf("")
    /** The packet being read: its place among the ones shown. */
    var packet by mutableStateOf<Int?>(null)
    var stream by mutableStateOf<Flow?>(null)

    fun show(filter: String) {
        this.filter = filter
        view = 0; packet = null; stream = null
    }
}

/** The packets a filter lets through, kept up to date as more arrive. */
private class Shown {
    var count by mutableIntStateOf(0)
    private val index = ArrayList<Int>()
    fun add(more: List<Int>) { index += more; count = index.size }
    operator fun get(i: Int) = index[i]
}

@Composable
private fun rememberShown(c: Capture, filter: CaptureFilter, text: String): Shown {
    // an "app" filter looks again when more apps are known
    val shown = remember(c, filter, if ("app" in text) c.known else 0) { Shown() }
    LaunchedEffect(shown) {
        var at = 0
        snapshotFlow { c.count }.collect { n ->
            val from = at
            val more = withContext(Dispatchers.Default) { (from until n).filter { filter.matches(c.packet(it), c) } }
            shown.add(more)
            at = n
        }
    }
    return shown
}

private fun size(bytes: Long) = when {
    bytes < 1000 -> "$bytes B"
    bytes < 1_000_000 -> "%.1f kB".format(bytes / 1e3)
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1e6)
    else -> "%.2f GB".format(bytes / 1e9)
}

private fun many(n: Int, what: String) = "%,d %s".format(n, if (n == 1) what else what + "s")

private fun Capture.who(address: String) = name(address) ?: address
private fun Capture.remote(f: Flow) = if (f.b in mine && f.a !in mine) f.a to f.aPort else f.b to f.bPort
private fun tone(p: Packet) = when {
    p.problem != null -> Tone.Danger
    p.protocol in setOf("DNS", "mDNS", "LLMNR") -> Tone.Accent
    p.protocol in setOf("TLS", "QUIC", "HTTP") -> Tone.Success
    p.protocol in setOf("ARP", "ICMP", "ICMPv6", "DHCP") -> Tone.Warning
    else -> Tone.Neutral
}

@Composable
fun CaptureTool(onBack: () -> Unit, open: (Tool, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = CaptureSession.current
    val broker by rememberBrokerState()
    var picking by remember { mutableStateOf<List<CaptureInterface>?>(null) }
    var flow by remember { mutableStateOf<Flow?>(null) }

    val parsed = remember(CaptureUi.filter) { runCatching { CaptureFilter.parse(CaptureUi.filter) } }
    var filter by remember { mutableStateOf(CaptureFilter.EVERYTHING) }
    // while a filter is being typed and makes no sense yet, the last one that did stays
    parsed.getOrNull()?.let { filter = it }
    val shown = c?.let { rememberShown(it, filter, CaptureUi.filter) }

    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun start(on: CaptureInterface) {
        picking = null
        CaptureUi.packet = null; CaptureUi.stream = null
        if (Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        CaptureService.start(ctx, on)
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.tcpdump.pcap")) { uri ->
        if (uri != null && c != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { o -> c.file.inputStream().use { it.copyTo(o) } } }.isSuccess }
            if (ok) c.saved = true
            Toast.makeText(ctx, if (ok) "Saved. Wireshark opens it too" else "It could not be saved", Toast.LENGTH_SHORT).show()
        }
    }
    var replaceWith by remember { mutableStateOf<(() -> Unit)?>(null) }
    /** Runs [next], which takes the place of this capture, after asking if that would lose it. */
    fun replacing(next: () -> Unit) { if (c != null && !c.saved && c.count > 0) replaceWith = next else next() }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            CaptureUi.show("")
            CaptureSession.open(ctx, fileName(ctx, uri)) { ctx.contentResolver.openInputStream(uri)!! }
        }
    }

    val packet = CaptureUi.packet
    val stream = CaptureUi.stream
    BackHandler(enabled = packet != null || stream != null) { if (stream != null) CaptureUi.stream = null else CaptureUi.packet = null }
    if (c != null && stream != null) { StreamPage(c, stream); return }
    if (c != null && shown != null && packet != null && packet < shown.count) {
        PacketPage(c, shown, packet, open)
        return
    }

    Scaffold(
        topBar = { PlaitAppBar("Packet capture", onBack = onBack) },
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            PlaitPageBar(actions = {
                PlaitLabelTile("Open", PlaitIcon.Files, { replacing { opener.launch(arrayOf("*/*")) } }, width = 40.dp, height = 40.dp, enabled = c?.running != true)
                if (c != null && c.live) PlaitLabelTile("Save", PlaitIcon.Save, {
                    saver.launch("capture-" + SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".pcap")
                }, width = 40.dp, height = 40.dp, enabled = !c.running && c.count > 0)
            }, fab = {
                if (c != null && c.live && c.running) PlaitFab(PlaitIcon.StopFill, { CaptureSession.stop() }, contentDescription = "Stop capturing", destructive = true)
                else if (broker == Broker.State.READY) PlaitFab(PlaitIcon.Record, {
                    replacing {
                        val on = CaptureSession.interfaces(ctx)
                        when (on.size) {
                            0 -> Toast.makeText(ctx, "This phone is not on any network", Toast.LENGTH_SHORT).show()
                            1 -> start(on.first())
                            else -> picking = on
                        }
                    }
                }, contentDescription = "Start capturing")
            })
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (c == null) Idle(broker) else {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaitSegmented(listOf("Packets", "Connections", "Summary"), CaptureUi.view, { CaptureUi.view = it })
                    Status(c, shown!!)
                    c.error?.let { Trouble(it) }
                }
                when (CaptureUi.view) {
                    0 -> Packets(c, shown!!, parsed.exceptionOrNull()?.message)
                    1 -> Connections(c) { flow = it }
                    else -> Summary(c)
                }
            }
        }
    }

    picking?.let { all ->
        PlaitScrollSheet({ picking = null }, title = "Capture on") {
            SettingsGroup(sidePadding = 0.dp) {
                all.forEachIndexed { i, on ->
                    row { SettingsRow(on.label, subtitle = if (i == 0) "In use now · ${on.name}" else on.name, icon = icon(on), chevron = false, onClick = { start(on) }) }
                }
            }
        }
    }
    replaceWith?.let { next ->
        PlaitDialog(
            onDismiss = { replaceWith = null }, title = "Replace this capture?",
            confirm = "Replace", onConfirm = { replaceWith = null; next() }, destructive = true,
        ) { Text("What it captured (${many(c?.count ?: 0, "packet")}) has not been saved.") }
    }
    if (c != null) flow?.let { f -> FlowSheet(c, f, { flow = null }, open) }
}

private fun icon(on: CaptureInterface) = when {
    on.label == "Wi-Fi" || on.label == "Hotspot" -> PlaitIcon.Wifi
    on.label.startsWith("Mobile") -> PlaitIcon.Signal
    on.label == "Tailscale" || on.label == "WireGuard" || on.label == "VPN" -> PlaitIcon.Lock
    on.label == "Bluetooth" -> PlaitIcon.Bluetooth
    else -> PlaitIcon.Lan
}

private fun fileName(ctx: Context, uri: Uri): String = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: "Capture file"

@Composable
private fun Idle(broker: Broker.State) {
    val ctx = LocalContext.current
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (broker != Broker.State.READY) BrokerNotice("Capturing needs Broker", "Android does not let apps see packets. PlaitOS reads them and Broker passes them on. A saved capture opens without it.", broker)
        PlaitEmptyState(PlaitIcon.Lan, "See what this phone sends and receives",
            text = "Every app's packets, and what devices on your network announce to everyone. What other devices say to each other does not reach this phone.",
            action = if (remember { CaptureSession.hasLast(ctx) }) "Reopen the last capture" else null, onAction = { CaptureSession.openLast(ctx) })
    }
}

@Composable
private fun Trouble(message: String) {
    NoticeCard(Tone.Warning, Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(message.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium)
            if ("not allowed" in message) BrokerReviewButton()
        }
    }
}

@Composable
private fun Status(c: Capture, shown: Shown) {
    Row(Modifier.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (c.running) PlaitSpinner(size = 18.dp)
        val packets = if (CaptureUi.view == 0 && CaptureUi.filter.isNotBlank()) "${"%,d".format(shown.count)} of ${"%,d".format(c.count)} packets" else many(c.count, "packet")
        Text("${c.title} · $packets · ${size(c.bytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// -------------------------------------------------------------------- packets

private val QUICK = listOf("All" to "", "DNS" to "dns", "Web" to "web", "Broadcast" to "broadcast", "Problems" to "problems")

@Composable
private fun Packets(c: Capture, shown: Shown, wrong: String?) {
    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp)) {
        PlaitSearchField(CaptureUi.filter, { CaptureUi.filter = it }, "Filter: an app, address, dns, port 443…")
        if (wrong != null) Text(wrong, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    PlaitChipStrip(40.dp) {
        QUICK.forEach { (label, f) -> PlaitStripChip(label, CaptureUi.filter.trim() == f) { CaptureUi.filter = f } }
    }
    if (shown.count == 0) {
        Text(if (c.count > 0) "No packets match" else if (c.running) "Waiting for packets" else "No packets", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val list = rememberLazyListState()
    // The newest packet stays in view until the user scrolls up, and again once they scroll back down
    var follow by remember(c) { mutableStateOf(c.running) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) follow = false }
    LaunchedEffect(list, c) { snapshotFlow { !list.isScrollInProgress && !list.canScrollForward }.collect { if (it && c.running && !dragged) follow = true } }
    LaunchedEffect(shown.count, follow) { if (follow && shown.count > 0) list.scrollToItem(shown.count - 1) }
    val start = c.startMicros
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(vertical = 4.dp)) {
        items(shown.count, key = { it }) { i ->
            val p = c.packet(shown[i])
            PacketRow(c, p, start) { CaptureUi.packet = i }
        }
    }
}

@Composable
private fun PacketRow(c: Capture, p: Packet, start: Long, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    c.known // names an app that becomes known while the row is on screen
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StateChip(p.protocol, tone(p))
            Text("${c.who(p.src)} → ${c.who(p.dst)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("%.3f".format((p.micros - start) / 1e6), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        val app = p.flow?.let { c.app(it.uid) }
        Text(listOfNotNull(p.problem, p.info.takeIf { it != p.problem }, app).joinToString(" · "), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            color = if (p.problem != null) colors.error else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One packet: every protocol in it, and its bytes. */
@Composable
private fun PacketPage(c: Capture, shown: Shown, at: Int, open: (Tool, String) -> Unit) {
    val p = c.packet(shown[at])
    val bytes by produceState<ByteArray?>(null, p) { value = null; value = withContext(Dispatchers.IO) { c.bytes(p) } }
    val d = remember(bytes) { bytes?.let { Dissection(it, p.link, detail = true) } }
    var marked by remember(p) { mutableStateOf<Layer?>(null) }
    var flowSheet by remember(p) { mutableStateOf(false) }
    val list = rememberLazyListState()
    Scaffold(
        topBar = { PlaitAppBar("Packet ${"%,d".format(p.number)}", onBack = { CaptureUi.packet = null }) },
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            PlaitPageBar(actions = {
                PlaitLabelTile("Previous", PlaitIcon.KeyboardArrowUp, { CaptureUi.packet = at - 1 }, width = 40.dp, height = 40.dp, enabled = at > 0)
                PlaitLabelTile("Next", PlaitIcon.KeyboardArrowDown, { CaptureUi.packet = at + 1 }, width = 40.dp, height = 40.dp, enabled = at + 1 < shown.count)
                if (p.flow != null) PlaitLabelTile("Connection", PlaitIcon.Hub, { flowSheet = true }, width = 40.dp, height = 40.dp)
            }, fab = {})
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), list, contentPadding = PaddingValues(12.dp)) {
            item {
                PlaitTextCard(p.protocol, Modifier.padding(bottom = 8.dp)) {
                    Text(p.info, style = MaterialTheme.typography.bodyMedium)
                    p.problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    PlaitFact("From", end(c, p.src, p.srcPort))
                    PlaitFact("To", end(c, p.dst, p.dstPort))
                    p.flow?.let { c.app(it.uid) }?.let { PlaitFact("App", it) }
                    PlaitFact("Time", SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(p.micros / 1000)))
                    PlaitFact("Size", "${"%,d".format(p.length)} bytes" + if (p.stored < p.length) ", ${"%,d".format(p.stored)} kept" else "")
                }
            }
            d?.layers?.let { layers ->
                items(layers) { l ->
                    PlaitCard(Modifier.fillMaxWidth().padding(bottom = 8.dp), onClick = { marked = if (marked === l) null else l }) {
                        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(l.title, style = MaterialTheme.typography.titleSmall, color = if (marked === l) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            l.fields.forEach { (name, value) -> PlaitFact(name, value, small = true) }
                        }
                    }
                }
            }
            bytes?.let { b ->
                item { SectionLabel(marked?.let { "Bytes of ${it.title}" } ?: "Bytes") }
                items((b.size + 7) / 8) { row -> HexRow(b, row * 8, marked) }
            }
        }
    }
    LaunchedEffect(p) { list.scrollToItem(0) }
    if (flowSheet) p.flow?.let { FlowSheet(c, it, { flowSheet = false }, open) }
}

private fun end(c: Capture, address: String, port: Int): String {
    val where = if (port == 0) address else if (':' in address) "[$address]:$port" else "$address:$port"
    return c.name(address)?.let { "$it\n$where" } ?: where
}

@Composable
private fun HexRow(b: ByteArray, from: Int, marked: Layer?) {
    val colors = MaterialTheme.colorScheme
    val on = SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer)
    val range = from until minOf(from + 8, b.size)
    Text(buildAnnotatedString {
        withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append("%04x  ".format(from)) }
        for (i in from until from + 8) {
            val s = if (i in range) "%02x ".format(b[i]) else "   "
            if (marked != null && i in range && i >= marked.start && i < marked.end) withStyle(on) { append(s) } else append(s)
        }
        append(" ")
        for (i in range) {
            val ch = (b[i].toInt() and 0xff).let { if (it in 32..126) it.toChar() else '·' }
            if (marked != null && i >= marked.start && i < marked.end) withStyle(on) { append(ch) } else append(ch)
        }
    }, Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, softWrap = false)
}

// -------------------------------------------------------------------- connections

@Composable
private fun Connections(c: Capture, onOpen: (Flow) -> Unit) {
    val n = c.count
    val flows = remember(c, n, c.known) { c.flows().sortedByDescending { it.bytes }.take(500) }
    val icons = rememberAppIcons()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
        if (flows.isEmpty()) item { Text("No connections yet", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(flows) { f ->
            val (address, port) = c.remote(f)
            val app = c.app(f.uid)
            ListRow(
                c.who(address), subtitle = listOfNotNull(app, f.protocol, ConnParse.PORT_NAMES[port]?.takeIf { f.protocol == f.transport } ?: "port $port", if (f.problems > 0) if (f.problems == 1) "1 problem" else "${f.problems} problems" else null).joinToString(" · "),
                lead = { AppOrTile(icons, f.uid, if (c.device(address) != null) PlaitIcon.Devices else PlaitIcon.Browser) },
                meta = size(f.bytes), onClick = { onOpen(f) },
            )
        }
    }
}

@Composable
private fun rememberAppIcons(): Apps { val ctx = LocalContext.current; return remember { Apps(ctx, emptyMap()) } }

@Composable
private fun AppOrTile(apps: Apps, uid: Int, icon: Int) {
    val image = if (uid >= 0) apps.icon(uid) else null
    if (image != null) Image(image, null, Modifier.size(40.dp).clip(CircleShape)) else TonalTile(icon)
}

/** A connection: what it is, and where to go from it. */
@Composable
private fun FlowSheet(c: Capture, f: Flow, dismiss: () -> Unit, open: (Tool, String) -> Unit) {
    val (address, port) = c.remote(f)
    val device = c.device(address)
    fun go(tool: Tool, host: String) { dismiss(); CaptureUi.packet = null; open(tool, host) }
    PlaitScrollSheet(dismiss, title = c.who(address)) {
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            c.app(f.uid)?.let { PlaitFact("App", it) }
            PlaitFact("Between", "${hostPort(f.a, f.aPort)}\n${hostPort(f.b, f.bPort)}")
            PlaitFact("Protocol", if (f.protocol == f.transport) f.transport else "${f.protocol} over ${f.transport}")
            PlaitFact("Seen", "${many(f.packets, "packet")}, ${size(f.bytes)}" + if (f.problems > 0) ", ${f.problems} with problems" else "")
        }
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Show its packets", icon = PlaitIcon.Filter, onClick = {
                dismiss()
                CaptureUi.show("${f.transport.lowercase()} ${f.a} ${f.b} port ${f.aPort} port ${f.bPort}")
            }) }
            row { SettingsRow("Read what was sent", icon = PlaitIcon.Subject, onClick = { dismiss(); CaptureUi.stream = f }) }
            if (device != null) row { SettingsRow("Open this device", icon = PlaitIcon.Devices, onClick = { dismiss(); ScanNav.device = device.ip }) }
            else row { SettingsRow("Who owns it", icon = Tool.WHOIS.icon, onClick = { go(Tool.WHOIS, address) }) }
            if (f.protocol == "TLS") row { SettingsRow("Inspect its certificate", icon = Tool.TLS.icon, onClick = { go(Tool.TLS, "${c.name(address)?.takeIf { '.' in it && ' ' !in it } ?: address}:$port") }) }
            row { SettingsRow("Ping", icon = Tool.PING.icon, onClick = { go(Tool.PING, address) }) }
        }
    }
}

private fun hostPort(address: String, port: Int) = if (':' in address) "[$address]:$port" else "$address:$port"

/** What both sides of a connection said, as far as it can be read. */
@Composable
private fun StreamPage(c: Capture, f: Flow) {
    val said by produceState<List<Pair<Boolean, ByteArray>>?>(null, f) { value = withContext(Dispatchers.IO) { c.conversation(f) } }
    val (address, _) = c.remote(f)
    Scaffold(topBar = { PlaitAppBar(c.who(address), onBack = { CaptureUi.stream = null }) }, contentWindowInsets = WindowInsets(0)) { pad ->
        SelectionContainer {
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (f.protocol in setOf("TLS", "QUIC", "WireGuard", "ESP")) item {
                    NoticeCard(Tone.Accent) { Text("This connection is encrypted (${f.protocol}). Only its start, if it was captured, can be read.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
                }
                val all = said
                if (all == null) item { PlaitSpinner() }
                else if (all.isEmpty()) item { Text("It carried no data.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else {
                    items(all) { (fromA, data) ->
                        NoticeCard(if (fromA) Tone.Accent else Tone.Neutral, Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${c.who(if (fromA) f.a else f.b)} · ${"%,d".format(data.size)} bytes", style = MaterialTheme.typography.labelMedium)
                                Mono(readable(data))
                            }
                        }
                    }
                    if (all.sumOf { it.second.size } >= 128 * 1024) item { Text("There is more: this shows the first 128 kB.", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

private fun readable(b: ByteArray): String = buildString {
    val n = minOf(b.size, 4000)
    for (i in 0 until n) (b[i].toInt() and 0xff).let { append(if (it in 32..126 || it == 10 || it == 9) it.toChar() else if (it == 13) "" else '·') }
    if (b.size > n) append("\n… ${"%,d".format(b.size - n)} more bytes")
}

// -------------------------------------------------------------------- summary

private class Totals(val protocols: List<Pair<String, Long>>, val apps: List<Pair<Int, Long>>, val addresses: List<Pair<String, Long>>, val problems: Int, val seconds: Double, val bytes: Long)

private fun totals(c: Capture): Totals {
    val protocols = HashMap<String, Long>()
    val addresses = HashMap<String, Long>()
    var problems = 0
    var bytes = 0L
    val n = c.count
    for (i in 0 until n) {
        val p = c.packet(i)
        protocols.merge(p.protocol, p.length.toLong(), Long::plus)
        for (a in setOf(p.src, p.dst)) if (a !in c.mine) addresses.merge(a, p.length.toLong(), Long::plus)
        if (p.problem != null) problems++
        bytes += p.length
    }
    val apps = c.flows().filter { it.uid >= 0 }.groupBy { it.uid }.map { (uid, f) -> uid to f.sumOf { it.bytes } }
    fun <T> top(l: List<Pair<T, Long>>) = l.sortedByDescending { it.second }.take(8)
    return Totals(top(protocols.toList()), top(apps), top(addresses.toList()), problems, if (n > 1) (c.packet(n - 1).micros - c.packet(0).micros) / 1e6 else 0.0, bytes)
}

@Composable
private fun Summary(c: Capture) {
    val totals by produceState<Totals?>(null, c) {
        snapshotFlow { c.count to c.known }.collect {
            value = withContext(Dispatchers.Default) { totals(c) }
            delay(1000) // often enough to watch; what came meanwhile is counted next time
        }
    }
    val t = totals ?: return
    val icons = rememberAppIcons()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            PlaitTextCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                PlaitFact("Length", if (t.seconds >= 60) "%d min %02d s".format(t.seconds.toInt() / 60, t.seconds.toInt() % 60) else "%.1f s".format(t.seconds))
                if (t.seconds > 0) PlaitFact("On average", "${size((t.bytes / t.seconds).toLong())} a second")
            }
        }
        if (t.problems > 0) item {
            SettingsGroup { row { SettingsRow("${many(t.problems, "packet")} with problems", subtitle = "Resets, packets sent again, names not found", icon = PlaitIcon.Warning, onClick = { CaptureUi.show("problems") }) } }
        }
        if (t.protocols.isNotEmpty()) item {
            SectionLabel("Protocols")
            PlaitTextCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                t.protocols.forEach { (name, n) ->
                    Column(Modifier.clickable { CaptureUi.show(name.lowercase()) }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row { Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(size(n), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        PlaitProgressBar(n / t.bytes.coerceAtLeast(1).toFloat())
                    }
                }
            }
        }
        if (t.apps.isNotEmpty()) item {
            SectionLabel("Apps")
            SettingsGroup { t.apps.forEach { (uid, n) -> row { ListRow(c.app(uid) ?: "uid $uid", lead = { AppOrTile(icons, uid, PlaitIcon.Apps) }, meta = size(n), onClick = { CaptureUi.show("app \"${c.app(uid)}\"") }) } } }
        }
        if (t.addresses.isNotEmpty()) item {
            SectionLabel("Talking with")
            SettingsGroup { t.addresses.forEach { (a, n) ->
                row { ListRow(c.who(a), subtitle = a.takeIf { c.name(a) != null }, lead = { TonalTile(if (c.device(a) != null) PlaitIcon.Devices else PlaitIcon.Browser) }, meta = size(n),
                    onClick = { CaptureUi.show("host $a") }) }
            } }
        }
    }
}
