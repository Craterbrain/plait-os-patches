package app.plait.shares

import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.plait.design.*
import app.plait.design.ButtonKind
import app.plait.design.NoticeCard
import app.plait.design.PlaitButton
import app.plait.design.PlaitCheckbox
import app.plait.design.PlaitDialog
import app.plait.design.PlaitFab
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitFilterChip
import app.plait.design.PlaitIcon
import app.plait.design.PlaitIconButton
import app.plait.design.PlaitMenu
import app.plait.design.PlaitMenuItem
import app.plait.design.PlaitMessageDialog
import app.plait.design.PlaitSheet
import app.plait.design.PlaitSpinner
import app.plait.design.PlaitTextField
import app.plait.design.PlaitTheme
import app.plait.design.PlaitTopBar
import app.plait.design.SectionLabel
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow
import app.plait.design.SwitchRow
import app.plait.design.Tone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) restorePendingSaves()
    }

    private fun restorePendingSaves() {
        lifecycleScope.launch(Dispatchers.IO) { PendingSaveNotifications.restore(applicationContext) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PlaitTheme { SharesScreen() } }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) {
            val prefs = getPreferences(MODE_PRIVATE)
            if (!prefs.getBoolean("askedPendingSaveNotifications", false)) {
                prefs.edit().putBoolean("askedPendingSaveNotifications", true).apply()
                notifications.launch(POST_NOTIFICATIONS)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED) {
            restorePendingSaves()
        }
    }
}

@Composable
private fun SharesScreen() {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    var shares by remember { mutableStateOf<List<Share>?>(null) }
    LaunchedEffect(appContext) {
        withContext(Dispatchers.IO) { ShareStore.all(appContext) }
        shares = ShareStore.all(appContext)
    }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Share?>(null) }
    var removing by remember { mutableStateOf<Share?>(null) }
    var message by remember { mutableStateOf<String?>(null) }


    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = { PlaitTopBar("Network shares", Modifier.statusBarsPadding(), showAppVersion = true) },
        floatingActionButton = { PlaitFab(PlaitIcon.Add, { adding = true }, text = "Add share") },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            val saved = shares ?: return@LazyColumn
            if (saved.isEmpty()) {
                item {
                    NoticeCard(Tone.Neutral, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("No shares yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Add a folder shared from a computer or NAS on your network: SMB (Windows, Mac, " +
                                    "Samba), NFS, SFTP, FTP or WebDAV (Nextcloud). It then shows in Files beside the phone's storage, and in every app's file " +
                                    "picker.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                item { SectionLabel("In Files") }
                item {
                    SettingsGroup {
                        saved.forEach { share ->
                            row {
                                ShareRow(share, open = { openInFiles(context, share) { message = it } },
                                    edit = { editing = share }, remove = { removing = share })
                            }
                        }
                    }
                }
                item {
                    Text(
                        "Tap a share to open it in Files. Files open straight from the server; nothing is copied to " +
                            "the phone unless you copy it.",
                        Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (adding) AddShareSheet(onDismiss = { adding = false }) { added ->
        withContext(Dispatchers.IO) { ShareStore.save(appContext, added) }
        shares = ShareStore.all(appContext)
        adding = false
        message = if (added.size == 1) "${added[0].title} is in Files now." else "${added.size} shares are in Files now."
    }
    editing?.let { share ->
        EditShareSheet(share, onDismiss = { editing = null }) { changed ->
            withContext(Dispatchers.IO) { ShareStore.save(appContext, changed) }
            shares = ShareStore.all(appContext)
            editing = null
        }
    }
    removing?.let { share ->
        PlaitDialog("Remove ${share.title}?", "Remove", {
            removing = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { ShareStore.remove(appContext, share.id) }
                    shares = ShareStore.all(appContext)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = describeRemoteError(e, share.server)
                }
            }
        },
            { removing = null }, destructive = true) {
            Text("It leaves Files. Nothing on ${share.server.address} is deleted.")
        }
    }
    message?.let { text ->
        PlaitMessageDialog(text, { message = null })
    }
}

@Composable
private fun ShareRow(share: Share, open: () -> Unit, edit: () -> Unit, remove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    SettingsRow(share.title, subtitle = share.summary, icon = PlaitIcon.Lan, onClick = open, chevron = false, trailing = {
        Box {
            PlaitIconButton(PlaitIcon.MoreVert, "More for ${share.title}", { menu = true })
            PlaitMenu(menu, { menu = false }) {
                PlaitMenuItem("Edit", { menu = false; edit() }, PlaitIcon.Edit)
                PlaitMenuItem("Remove", { menu = false; remove() }, PlaitIcon.Delete, destructive = true)
            }
        }
    })
}

private fun openInFiles(context: android.content.Context, share: Share, fail: (String) -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(ShareStore.rootUri(share), DocumentsContract.Root.MIME_TYPE_ITEM)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        fail("Files couldn't be opened. ${share.title} is in Files under Storage providers.")
    }
}

// ---------------------------------------------------------------------- adding

/** Where adding is: the server and login, then ticking its shares (or typing one when it won't list them). */
private enum class Step { Server, Pick, Type }

/** A share or export the server offered: its name (SMB) or path (NFS), and a line about it. */
private data class Offer(val name: String, val note: String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddShareSheet(onDismiss: () -> Unit, add: suspend (List<Share>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var found by remember { mutableStateOf(emptyList<FoundServer>()) }
    DisposableEffect(Unit) {
        val discovery = Discovery(context) { found = it }
        discovery.start()
        onDispose { discovery.stop() }
    }
    var protocol by remember { mutableStateOf(Protocol.SMB) }
    var address by remember { mutableStateOf("") }
    var foundPort by remember { mutableIntStateOf(0) }
    var login by remember { mutableStateOf(Login()) }
    var useAccount by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf(Step.Server) }
    var offered by remember { mutableStateOf(emptyList<Offer>()) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tls by remember { mutableStateOf(true) }
    var hostKey by remember { mutableStateOf("") }
    val nfs = protocol == Protocol.NFS
    /** SFTP, FTP, WebDAV: an account (or none), then a folder path; no share list. */
    val pathBased = protocol == Protocol.SFTP || protocol == Protocol.FTP || protocol == Protocol.WEBDAV

    /** WebDAV takes a URL ("https://cloud.example.com/remote.php/dav/files/me"): its scheme says https or not. */
    fun davUrl() = runCatching { java.net.URI(address.trim().let { if ("://" in it) it else "https://$it" }) }.getOrNull()

    fun server(): Server? {
        val (host, port) = if (protocol == Protocol.WEBDAV) {
            val u = davUrl() ?: return null
            if ((!u.scheme.equals("http", true) && !u.scheme.equals("https", true)) ||
                (u.port != -1 && u.port !in 1..65535)) return null
            (u.host?.removeSurrounding("[", "]") ?: return null) to u.port.coerceAtLeast(0)
        } else Server.parseAddress(address.trim().removePrefix("nfs://")) ?: return null
        val l = when {
            nfs -> Login(uid = login.uid, gid = login.gid)
            pathBased -> Login(login.user, login.password)
            useAccount -> login
            else -> Login()
        }
        val secure = if (protocol == Protocol.WEBDAV) !(davUrl()?.scheme.equals("http", true)) else tls
        return Server(host, if (port > 0) port else foundPort, l, protocol, tls = secure, hostKey = hostKey)
    }
    fun shareInAddress() = shareInAddress(address, nfs)

    fun find() {
        if (busy) return
        val server = server() ?: return
        val requestedAddress = address
        val inAddress = shareInAddress()
        val davPath = if (server.protocol == Protocol.WEBDAV) davUrl()?.path.orEmpty().ifEmpty { "/" } else ""
        busy = true; error = null
        scope.launch {
            try {
                if (pathBased) {
                    // Sign in once: the folder to start from (and SFTP's key, shown before it's kept)
                    val (key, folder) = withContext(Dispatchers.IO) {
                        when (server.protocol) {
                            Protocol.SFTP -> Sftp.probe(server)
                            Protocol.FTP -> null to Ftp.probe(server)
                            else -> null to davPath.also { Dav.probe(server, it) }
                        }
                    }
                    if (server != server() || requestedAddress != address) return@launch
                    if (key != null) hostKey = key
                    typed = folder
                    step = Step.Type
                    return@launch
                }
                val list: List<Offer>? = withContext(Dispatchers.IO) {
                    if (nfs) {
                        runCatching { Nfs.exports(server).map { Offer(it.path, it.groups.joinToString(", ").ifEmpty { "Everyone" }) } }
                            .getOrElse { e ->
                                if (e !is java.io.IOException || e is java.net.ConnectException ||
                                    e is java.net.UnknownHostException || e is java.net.SocketTimeoutException) throw e
                                null
                            }
                    } else {
                        Smb.findShares(server)?.map { Offer(it.name, it.remark) }
                    }
                }
                if (server != server() || requestedAddress != address) return@launch
                when {
                    inAddress.isNotBlank() -> { typed = inAddress; step = Step.Type }
                    list.isNullOrEmpty() -> step = Step.Type
                    else -> { offered = list; picked = if (list.size == 1) setOf(list[0].name) else emptySet(); step = Step.Pick }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (server == server() && requestedAddress == address) error = describeRemoteError(e, server)
            } finally {
                busy = false
            }
        }
    }

    /** Checks each share opens with this login, then adds them all. */
    fun addChecked(names: List<String>) {
        if (busy) return
        val server = server() ?: return
        busy = true; error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    names.forEach {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        when (server.protocol) {
                            Protocol.NFS -> Nfs.tryExport(server, it)
                            Protocol.SMB -> Smb.tryShare(server, it)
                            else -> probeFolder(Share("", server, it))
                        }
                    }
                }
                add(names.map {
                    // A folder's name; a server's top folder is "host (SFTP)", so shares of one server tell apart
                    val label = if (nfs || pathBased) it.trimEnd('/').substringAfterLast('/').ifEmpty { "${server.host} (${protocol.title})" } else it
                    Share(ShareStore.newId(), server, it, label)
                })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = describeRemoteError(e, server)
            } finally {
                busy = false
            }
        }
    }

    val where = server()?.address
    PlaitSheet(onDismiss, title = when (step) {
        Step.Server -> "Add a share"
        Step.Pick -> if (nfs) "Exports on $where" else "Shares on $where"
        Step.Type -> if (pathBased) "Folder on $where" else if (nfs) "Export on $where" else "Share on $where"
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                Step.Server -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Protocol.entries.forEach { p ->
                            PlaitFilterChip(p.title, protocol == p, { protocol = p; foundPort = 0; error = null; hostKey = "" })
                        }
                    }
                    Text(
                        when (protocol) {
                            Protocol.NFS -> "NFS: Linux servers and NASes. The server trusts the user and group ID below, " +
                                "so use the IDs of the files' owner on the server."
                            Protocol.SMB -> "SMB: Windows, Mac (File Sharing), Linux Samba and most NASes."
                            Protocol.SFTP -> "SFTP: any computer you can reach with SSH (Linux, Mac with Remote Login, NASes)."
                            Protocol.FTP -> "FTP: older NASes, routers with a USB disk, hosting accounts."
                            Protocol.WEBDAV -> "WebDAV: Nextcloud, ownCloud, many NASes and web hosts. Type the folder's address."
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val nearby = found.filter { it.protocol == protocol }
                    if (nearby.isNotEmpty()) {
                        Text("On this network", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            nearby.forEach { s ->
                                PlaitFilterChip(s.name, address == s.host, {
                                    address = s.host; hostKey = ""; foundPort = if (s.port == s.protocol.defaultPort) 0 else s.port
                                })
                            }
                        }
                    }
                    PlaitTextField(address, { address = it; foundPort = 0; hostKey = "" }, "Server",
                        placeholder = when (protocol) {
                            Protocol.SMB -> "nas.local, 192.168.1.20 or \\\\pc\\Share"
                            Protocol.WEBDAV -> "https://cloud.example.com/remote.php/dav/files/me"
                            else -> "nas.local or 192.168.1.20"
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next))
                    when {
                        nfs -> NfsIdFields(login) { login = it }
                        pathBased -> {
                            AccountFields(login, optional = protocol != Protocol.SFTP) { login = it }
                            if (protocol == Protocol.FTP) SwitchRow("Encrypted (FTPS)", tls, { tls = it },
                                subtitle = if (tls) "Needs a server with FTPS" else "Password and files go unencrypted: only on a network you trust")
                        }
                        else -> LoginFields(useAccount, { useAccount = it }, login) { login = it }
                    }
                }
                Step.Pick -> PickShares(
                    nfs, offered, picked,
                    toggle = { name -> picked = if (name in picked) picked - name else picked + name },
                    choose = { name, on -> picked = if (on) picked + name else picked - name },
                    typeName = { step = Step.Type },
                )
                Step.Type -> {
                    Text(when {
                        pathBased -> "Signed in. Which folder should Files open? (Its subfolders come with it.)"
                        nfs -> "The server didn't list its exports. Type the export's path, as the server shares it."
                        else -> "The server didn't list its shares. Type the share's name, as it's called on the server."
                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PlaitTextField(typed, { typed = it }, if (pathBased) "Folder" else if (nfs) "Export" else "Share",
                        placeholder = if (pathBased || nfs) "/srv/media" else "Media")
                    if (protocol == Protocol.SFTP && hostKey.isNotEmpty()) {
                        NoticeCard(Tone.Neutral, Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Server key", style = MaterialTheme.typography.labelLarge)
                                Text(hostKey, style = MaterialTheme.typography.bodySmall)
                                Text("It's kept with the share; if the server ever shows another key, the share stops " +
                                    "connecting instead of trusting it. On the server, `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` shows it.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            error?.let { text ->
                NoticeCard(Tone.Danger, Modifier.fillMaxWidth()) {
                    Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (step != Step.Server) PlaitButton("Back", { if (!busy) { step = Step.Server; error = null } }, kind = ButtonKind.Text)
                Spacer(Modifier.weight(1f))
                if (busy) PlaitSpinner(size = 24.dp)
                when (step) {
                    Step.Server -> PlaitFilledButton(::find, enabled = !busy && server() != null && when (protocol) {
                        Protocol.SFTP -> login.user.isNotBlank()
                        Protocol.SMB -> !useAccount || login.user.isNotBlank()
                        else -> true
                    }) { Text(when { nfs -> "Find exports"; pathBased -> "Connect"; else -> "Find shares" }) }
                    Step.Pick -> PlaitFilledButton({ addChecked(offered.map { it.name }.filter { it in picked }) },
                        enabled = !busy && picked.isNotEmpty()) {
                        Text(if (picked.size > 1) "Add ${picked.size}" else "Add")
                    }
                    Step.Type -> PlaitFilledButton({
                        val t = typed.trim()
                        addChecked(listOf(when {
                            nfs -> "/" + t.trim('/')
                            pathBased -> if (t.startsWith("/")) t else "/$t"
                            else -> t.trim('/', '\\')
                        }))
                    }, enabled = !busy && typed.isNotBlank()) { Text("Add") }
                }
            }
        }
    }
}

@Composable
private fun PickShares(
    nfs: Boolean,
    offered: List<Offer>,
    picked: Set<String>,
    toggle: (String) -> Unit,
    choose: (String, Boolean) -> Unit,
    typeName: () -> Unit,
) {
    Text(if (nfs) "Tick the exports to add to Files." else "Tick the shares to add to Files.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsGroup(sidePadding = 0.dp) {
        offered.forEach { s ->
            row {
                SettingsRow(s.name, subtitle = s.note.ifBlank { null }, icon = PlaitIcon.Folder,
                    onClick = { toggle(s.name) },
                    chevron = false, trailing = {
                        PlaitCheckbox(s.name in picked, { on -> choose(s.name, on) })
                    })
            }
        }
    }
    PlaitButton(if (nfs) "Type an export's path instead" else "Type a share's name instead",
        typeName, kind = ButtonKind.Text)
}

@Composable
private fun LoginFields(useAccount: Boolean, setUseAccount: (Boolean) -> Unit, login: Login, change: (Login) -> Unit) {
    var showPassword by remember { mutableStateOf(false) }
    SwitchRow("Sign in with an account", useAccount, setUseAccount,
        subtitle = if (useAccount) "The account on the server (on Windows, your Windows sign-in)" else "As a guest")
    if (useAccount) {
        PlaitTextField(login.user, { change(login.copy(user = it)) }, "User name", keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
        PlaitTextField(login.password, { change(login.copy(password = it)) }, "Password", Modifier.semantics { password() },
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            trailing = { PlaitIconButton(if (showPassword) PlaitIcon.VisibilityOff else PlaitIcon.Visibility,
                if (showPassword) "Hide password" else "Show password", { showPassword = !showPassword }) })
        PlaitTextField(login.domain, { change(login.copy(domain = it)) }, "Domain (usually empty)")
    }
}

/** User name and password, with no guest switch (SFTP needs one; FTP and WebDAV may go without). */
@Composable
private fun AccountFields(login: Login, optional: Boolean, change: (Login) -> Unit) {
    var showPassword by remember { mutableStateOf(false) }
    PlaitTextField(login.user, { change(login.copy(user = it)) }, if (optional) "User name (empty: anonymous)" else "User name",
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
    PlaitTextField(login.password, { change(login.copy(password = it)) }, "Password", Modifier.semantics { password() },
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        trailing = { PlaitIconButton(if (showPassword) PlaitIcon.VisibilityOff else PlaitIcon.Visibility,
                if (showPassword) "Hide password" else "Show password", { showPassword = !showPassword }) })
}

/** NFS's "login": the user and group ID the server checks files against. */
@Composable
private fun NfsIdFields(login: Login, change: (Login) -> Unit) {
    var uid by remember { mutableStateOf(login.uid.toString()) }
    var gid by remember { mutableStateOf(login.gid.toString()) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlaitTextField(uid, { v -> uid = v.filter(Char::isDigit).take(9); uid.toIntOrNull()?.let { change(login.copy(uid = it)) } }, "User ID", Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
        PlaitTextField(gid, { v -> gid = v.filter(Char::isDigit).take(9); gid.toIntOrNull()?.let { change(login.copy(gid = it)) } }, "Group ID", Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done))
    }
    Text("On Linux, `id` shows them (the first user is usually 1000). Synology: users start at 1026, group 100 (users).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------------------------------------------------------------------- editing

@Composable
private fun EditShareSheet(share: Share, onDismiss: () -> Unit, save: suspend (Share) -> Unit) {
    val scope = rememberCoroutineScope()
    val nfs = share.server.protocol == Protocol.NFS
    val pathBased = share.server.protocol in setOf(Protocol.SFTP, Protocol.FTP, Protocol.WEBDAV)
    var label by remember { mutableStateOf(share.title) }
    var useAccount by remember { mutableStateOf(!share.server.login.guest) }
    var login by remember { mutableStateOf(share.server.login) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    PlaitSheet(onDismiss, title = "Edit ${share.title}") {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaitTextField(label, { label = it }, "Name in Files", placeholder = share.name)
            Text("${share.name} on ${share.server.address} (${share.server.protocol.title})", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                nfs -> NfsIdFields(login) { login = it }
                pathBased -> AccountFields(login, optional = share.server.protocol != Protocol.SFTP) { login = it }
                else -> LoginFields(useAccount, { useAccount = it }, login) { login = it }
            }
            error?.let { text ->
                NoticeCard(Tone.Danger, Modifier.fillMaxWidth()) {
                    Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (busy) PlaitSpinner(Modifier.padding(end = 8.dp), size = 24.dp)
                PlaitFilledButton({
                    val newLogin = when {
                        nfs -> Login(uid = login.uid, gid = login.gid)
                        pathBased -> Login(login.user, login.password)
                        useAccount -> login
                        else -> Login()
                    }
                    val changed = share.copy(label = label.trim().ifEmpty { share.name }, server = share.server.copy(login = newLogin))
                    busy = true; error = null
                    scope.launch {
                        try {
                            // A changed login is tried before it's kept
                            if (changed.server != share.server) withContext(Dispatchers.IO) {
                                when {
                                    nfs -> Nfs.tryExport(changed.server, share.name)
                                    pathBased -> probeFolder(changed)
                                    else -> Smb.tryShare(changed.server, share.name)
                                }
                            }
                            save(changed)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = describeRemoteError(e, changed.server)
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy && when {
                    share.server.protocol == Protocol.SFTP -> login.user.isNotBlank()
                    nfs || pathBased -> true
                    else -> !useAccount || login.user.isNotBlank()
                }) { Text("Save") }
            }
        }
    }
}

// A share typed with the address (\\nas\Media, smb://nas/Media) is taken as the share
internal fun shareInAddress(address: String, nfs: Boolean) = address.trim().removePrefix("smb://").removePrefix("nfs://").removePrefix("\\\\").removePrefix("//")
    .replace('\\', '/').substringAfter('/', "").let { if (nfs && it.isNotEmpty()) "/$it" else it.substringBefore('/') }
