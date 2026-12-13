package app.plait.shield

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.plait.design.ListRow
import app.plait.design.NoticeCard
import app.plait.design.PlaitBottomStrip
import app.plait.design.PlaitCard
import app.plait.design.PlaitDialog
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitIcon
import app.plait.design.PlaitSheet
import app.plait.design.PlaitSwitch
import app.plait.design.PlaitTextField
import app.plait.design.PlaitTonalButton
import app.plait.design.SectionLabel
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow
import app.plait.design.StateChip
import app.plait.design.TonalTile
import app.plait.design.Tone
import app.plait.shield.vpn.Tunnels
import app.plait.shield.vpn.Tunnels.TsState
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Tunnels section shows in screenshots (no daemon). */
internal data class VpnFixture(val status: Tunnels.Status)

/** The Tunnels section's state: the daemon's status, polled through Broker while the section is open. */
internal class VpnModel(val fixture: VpnFixture?) {
    var status by mutableStateOf(fixture?.status ?: Tunnels.Status())
    var busy by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    private var openedAuthUrl: String? = null

    suspend fun poll(context: Context, allowed: Boolean) {
        if (fixture != null || !allowed) return
        val s = withContext(Dispatchers.IO) {
            runCatching { Tunnels.status() }.getOrElse { Tunnels.Status(error = it.message) }
        }
        status = s
        // Sign-in: open Tailscale's login page once when it appears (after turning Tailscale on)
        val url = s.tailscale.authUrl
        if (url != null && s.tailscale.state == TsState.NeedsLogin && url != openedAuthUrl) {
            openedAuthUrl = url
            openUrl(context, url)
        }
    }

    val anyOn get() = status.tailscale.wanted || status.wireguard.any { it.wanted }
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
internal fun rememberVpnModel(fixture: VpnFixture?): VpnModel = remember { VpnModel(fixture) }

/** The one-line state for the status card and the bottom strip. */
internal fun vpnSummary(s: Tunnels.Status): String {
    val parts = buildList {
        val ts = s.tailscale
        when {
            ts.connected -> add("Tailscale")
            ts.wanted && ts.state == TsState.NeedsLogin -> add("Tailscale (sign in)")
            ts.wanted -> add("Tailscale…")
        }
        s.wireguard.filter { it.wanted }.forEach { add(if (it.up) it.name else "${it.name}…") }
    }
    return if (parts.isEmpty()) "Off" else parts.joinToString(" · ")
}

/** What the section does: [run] shows a label while the block runs (off the main thread), then refreshes. */
internal class VpnActs(val run: (label: String, block: () -> String?) -> Unit)

@Composable
internal fun rememberVpnActs(m: VpnModel, allowed: Boolean): VpnActs {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(allowed) {
        VpnActs { label, block ->
            if (m.fixture == null) scope.launch {
                m.busy = label
                m.message = withContext(Dispatchers.IO) { runCatching { block() }.getOrElse { it.message ?: "failed" } }
                m.busy = null
                m.poll(context, allowed)
            }
        }
    }
}

/** The daily controls in thumb reach, just above the bottom bar: what is on, and one way to turn it all off. */
@Composable
internal fun VpnActions(m: VpnModel, acts: VpnActs) {
    PlaitBottomStrip {
        Column(Modifier.weight(1f)) {
            Text("Tunnels", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(m.busy ?: vpnSummary(m.status), style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
        if (m.anyOn) PlaitTonalButton(onClick = {
            val s = m.status
            acts.run("Turning off…") {
                val errors = buildList {
                    if (s.tailscale.wanted) Tunnels.tailscaleOff()?.let(::add)
                    s.wireguard.filter { it.wanted }.forEach { t -> Tunnels.wgDown(t.name)?.let(::add) }
                }
                errors.firstOrNull()
            }
        }, enabled = m.busy == null) { Text("Turn all off") }
    }
}

@Composable
internal fun VpnScreen(m: VpnModel, acts: VpnActs, allowed: Boolean, header: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val s = m.status
    val ts = s.tailscale

    // Counters and Tailscale's devices stay current while the section is open
    LaunchedEffect(lifecycle, allowed) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                m.poll(context, allowed)
                delay(3_000)
            }
        }
    }

    var editing by remember { mutableStateOf<Pair<String?, String>?>(null) }   // (old name or null, initial text)
    var importedName by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (text, name) = withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val text = runCatching { resolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
                val name = runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull()
                text to name
            }
            if (text == null) m.message = "Could not read that file" else {
                importedName = Tunnels.suggestName(name)
                editing = null to text
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!allowed) {
            item { header() }
            return@LazyColumn
        }
        item {
            Text(
                "Tailscale and WireGuard run as part of the system, both at once, beside Wi-Fi, mobile data and any VPN " +
                    "app. Each carries only its own networks, and those networks bypass a VPN app, even one set to " +
                    "block connections without VPN. A full tunnel (AllowedIPs 0.0.0.0/0) carries everything else " +
                    "too, ahead of any VPN app.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp),
            )
        }
        if (!s.available) {
            item {
                NoticeCard(Tone.Warning, Modifier.fillMaxWidth()) {
                    Text("This needs PlaitOS's tunnel service, which comes with a newer system update.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@LazyColumn
        }
        (m.message ?: s.error)?.let { msg ->
            item {
                NoticeCard(Tone.Warning, Modifier.fillMaxWidth()) { Text(msg, style = MaterialTheme.typography.bodyMedium) }
            }
        }

        // ------------------------------------------------------------ Tailscale
        item { SectionLabel("Tailscale") }
        if (!ts.wanted) {
            item {
                PlaitCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TonalTile(PlaitIcon.Hub)
                            Column(Modifier.weight(1f)) {
                                Text("Your tailnet", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Reach your own devices and the networks behind them from anywhere. Names like " +
                                        "nas.your-tailnet.ts.net work too, with any DNS provider.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        PlaitTonalButton(onClick = { acts.run("Starting Tailscale…") { Tunnels.tailscaleOn() } },
                            enabled = m.busy == null) { Text("Turn on Tailscale") }
                    }
                }
            }
        } else {
            item(key = "ts") {
                SettingsGroup(inset = 14.dp, sidePadding = 0.dp) {
                    row {
                        SettingsRow(
                            "Tailscale",
                            subtitle = if (ts.connected) listOfNotNull(ts.tailnet, ts.user).joinToString(" · ").ifEmpty { "Connected" }
                            else tsStateText(ts),
                            icon = PlaitIcon.Hub, chevron = false,
                            onClick = { acts.run("Stopping Tailscale…") { Tunnels.tailscaleOff() } },
                            trailing = {
                                PlaitSwitch(true, { on -> if (!on) acts.run("Stopping Tailscale…") { Tunnels.tailscaleOff() } })
                            },
                        )
                    }
                    if (ts.state == TsState.NeedsLogin && ts.authUrl != null) row {
                        SettingsRow("Sign in", subtitle = "Opens Tailscale's sign-in page", icon = PlaitIcon.Key,
                            onClick = { openUrl(context, ts.authUrl) })
                    }
                    if (ts.selfIp != null) row {
                        SettingsRow("This phone", subtitle = listOfNotNull(ts.selfName, ts.selfIp).joinToString(" · "),
                            icon = PlaitIcon.Devices)
                    }
                }
            }
            if (ts.peers.isNotEmpty()) {
                item { SectionLabel("Devices") }
                item(key = "peers") {
                    SettingsGroup(inset = 14.dp, sidePadding = 0.dp) {
                        ts.peers.forEach { p ->
                            row {
                                ListRow(
                                    p.name, subtitle = listOfNotNull(p.ip, p.os.ifEmpty { null }).joinToString(" · "),
                                    lead = { TonalTile(PlaitIcon.Devices) },
                                    trailing = { if (p.online) StateChip("Online", Tone.Success) else StateChip("Offline", Tone.Neutral) },
                                )
                            }
                        }
                    }
                }
            }
            if (ts.running && ts.state != TsState.NeedsLogin) item {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    PlaitTonalButton(onClick = { confirmSignOut = true }, enabled = m.busy == null) { Text("Sign out of Tailscale") }
                }
            }
        }

        // ------------------------------------------------------------ WireGuard
        item { SectionLabel("WireGuard") }
        item(key = "wg") {
            SettingsGroup(inset = 14.dp, sidePadding = 0.dp) {
                s.wireguard.forEach { t ->
                    row {
                        SettingsRow(
                            t.name,
                            subtitle = wgDetail(context, t),
                            icon = PlaitIcon.Key, chevron = false,
                            onClick = {
                                acts.run("Opening ${t.name}…") {
                                    val text = Tunnels.wgGet(t.name)
                                    if (text == null) "Could not read ${t.name}" else {
                                        editing = t.name to text
                                        null
                                    }
                                }
                            },
                            trailing = {
                                PlaitSwitch(t.wanted, { on ->
                                    acts.run(if (on) "Connecting ${t.name}…" else "Disconnecting ${t.name}…") {
                                        if (on) Tunnels.wgUp(t.name) else Tunnels.wgDown(t.name)
                                    }
                                })
                            },
                        )
                    }
                }
                row {
                    SettingsRow("Add tunnel", subtitle = "Import a .conf file, or create one", icon = PlaitIcon.Add,
                        onClick = { adding = true })
                }
            }
        }
    }

    if (adding) {
        PlaitSheet(onDismiss = { adding = false }, title = "Add a WireGuard tunnel") {
            SettingsGroup(inset = 14.dp, sidePadding = 0.dp) {
                row {
                    SettingsRow("Import a .conf file", subtitle = "From your VPN provider or your own server",
                        icon = PlaitIcon.Upload, onClick = { adding = false; importFile.launch(arrayOf("*/*")) })
                }
                row {
                    SettingsRow("Create or paste", subtitle = "Starts with a new key pair for this phone",
                        icon = PlaitIcon.Add, onClick = { adding = false; importedName = ""; editing = null to newConfig() })
                }
            }
        }
    }

    editing?.let { (old, initial) ->
        TunnelEditor(
            old, initial, importedName,
            onDismiss = { editing = null },
            onDelete = { name -> editing = null; acts.run("Deleting $name…") { Tunnels.wgDelete(name) } },
        ) { name, text ->
            val err = Tunnels.wgSave(name, text, replacing = old, existing = s.wireguard.map { it.name })
            if (err == null) {
                editing = null
                acts.run("Saved $name") { null }
            }
            err
        }
    }

    if (confirmSignOut) {
        PlaitDialog("Sign out of Tailscale?", "Sign out", {
            confirmSignOut = false
            acts.run("Signing out…") { Tunnels.tailscaleLogout() }
        }, { confirmSignOut = false }) { Text("This phone leaves your tailnet until you sign in again.") }
    }
}

private fun tsStateText(ts: Tunnels.Tailscale): String = when {
    ts.error != null && !ts.running -> ts.error
    !ts.running -> "Starting…"
    else -> when (ts.state) {
        TsState.Running -> "Connected"
        TsState.Starting -> "Connecting…"
        TsState.Stopped -> "Not connected"
        TsState.NeedsMachineAuth -> "Waiting for an admin to approve this phone"
        TsState.NeedsLogin -> "Sign in to connect"
        else -> "Starting…"
    }
}

private fun wgDetail(context: Context, t: Tunnels.WgTunnel): String = when {
    t.error != null && t.wanted -> t.error
    !t.wanted -> "Off · tap to edit"
    !t.up -> "Connecting…"
    else -> {
        val shake = if (t.handshakeMillis > 0) "handshake " +
            DateUtils.getRelativeTimeSpanString(t.handshakeMillis, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS)
        else "no handshake yet"
        val routes = if (t.full) " · all traffic" else ""
        "↓ ${Formatter.formatShortFileSize(context, t.rx)}  ↑ ${Formatter.formatShortFileSize(context, t.tx)} · $shake$routes"
    }
}

private fun newConfig(): String {
    val keys = KeyPair()
    return """
        [Interface]
        PrivateKey = ${keys.privateKey.toBase64()}
        Address = 10.0.0.2/32
        DNS = 10.0.0.1, home.arpa

        [Peer]
        PublicKey =
        Endpoint = vpn.example.com:51820
        AllowedIPs = 10.0.0.0/24, 192.168.1.0/24
    """.trimIndent() + "\n\n# This phone's public key, for the server: ${keys.publicKey.toBase64()}\n" +
        "# DNS: the server answers for the names listed after it (here home.arpa); other names keep the phone's DNS.\n"
}

@Composable
private fun TunnelEditor(
    old: String?, initial: String, suggested: String, onDismiss: () -> Unit, onDelete: (String) -> Unit,
    onSave: (String, String) -> String?,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(old ?: suggested) }
    var text by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    PlaitSheet(onDismiss = onDismiss, title = old ?: "New tunnel") {
        PlaitTextField(name, { name = it.trim() }, "Name")
        PlaitTextField(
            text, { text = it }, "Config", singleLine = false, minLines = 8, maxLines = 14,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        )
        Text(
            "Only the AllowedIPs networks go through the tunnel. With 0.0.0.0/0 or ::/0 it carries all traffic " +
                "and all DNS (one tunnel at a time); the local network stays on Wi-Fi, so printers, casting and " +
                "discovery keep working.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        // Confirm at the bottom, in thumb reach
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (old != null) PlaitTonalButton(onClick = { confirmDelete = true }) { Text("Delete") }
            PlaitFilledButton(onClick = {
                saving = true
                scope.launch {
                    error = withContext(Dispatchers.IO) { onSave(name, text) }
                    saving = false
                }
            }, enabled = !saving && name.isNotEmpty() && text.isNotBlank()) { Text("Save") }
        }
    }
    if (confirmDelete && old != null) {
        PlaitDialog("Delete $old?", "Delete", { confirmDelete = false; onDelete(old) }, { confirmDelete = false }, destructive = true) {
            Text("Its config and keys are removed from this phone.")
        }
    }
}
