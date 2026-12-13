package app.plait.backup

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.plait.design.NoticeCard
import app.plait.design.PlaitActionTile
import app.plait.design.PlaitBottomStrip
import app.plait.design.PlaitCheckbox
import app.plait.design.PlaitChipStrip
import app.plait.design.PlaitChoiceRow
import app.plait.design.PlaitDialog
import app.plait.design.PlaitEmptyState
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitGroupedRow
import app.plait.design.PlaitIcon
import app.plait.design.PlaitMenu
import app.plait.design.PlaitMenuItem
import app.plait.design.PlaitNavItem
import app.plait.design.PlaitNavigationBar
import app.plait.design.PlaitProgressBar
import app.plait.design.PlaitSearchField
import app.plait.design.PlaitSectionTitle
import app.plait.design.PlaitSheet
import app.plait.design.PlaitStripChip
import app.plait.design.PlaitStripIcon
import app.plait.design.PlaitTextButton
import app.plait.design.PlaitTextField
import app.plait.design.SectionLabel
import app.plait.design.StateChip
import app.plait.design.TonalTile
import app.plait.design.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The app's top-level sections, in the bottom bar. Settings is the gear at the top, never a section. */
enum class Tab(val label: String) { HOME("Home"), APPS("Apps"), PHONE_DATA("Phone data"), BACKUPS("Backups") }

private val Tab.icon: Int
    @DrawableRes get() = when (this) {
        Tab.HOME -> PlaitIcon.Home
        Tab.APPS -> PlaitIcon.Apps
        Tab.PHONE_DATA -> PlaitIcon.Contacts
        Tab.BACKUPS -> PlaitIcon.Archive
    }

/** What the sections can ask the activity to do (open a screen, ask Broker, open the share picker). */
class MainActions(
    val onTab: (Tab) -> Unit,
    val onSettings: () -> Unit,
    val onHistory: () -> Unit,
    /** Backs up [selection][BackupViewModel.selectedApps]: the Setup step, then the job. */
    val onBackUp: () -> Unit,
    /** Restores the selected backups: the Setup step, then the job. */
    val onRestore: () -> Unit,
    /** Copies the selected backups to the share (no setup, no grant). */
    val onCopy: () -> Unit,
    val onChooseShare: () -> Unit,
    val onStartSession: (Int) -> Unit,
    val onEndSession: () -> Unit,
)

/**
 * The root screen: a section's title (and its search and filter chips) at the top, its list in the middle, and its daily
 * action in the strip above the bottom bar, where the thumb rests. Picking backups turns the bar into their actions.
 */
@Composable
fun MainScreen(vm: BackupViewModel, tab: Tab, grantVersion: Int, actions: MainActions) {
    val selectingBackups = tab == Tab.BACKUPS && vm.selectedArchives.isNotEmpty()
    var sortSheet by remember { mutableStateOf(false) }
    if (sortSheet) SortSheet(vm, if (tab == Tab.BACKUPS) Flow.RESTORE else Flow.BACKUP) { sortSheet = false }
    var verifyPackage by remember { mutableStateOf<String?>(null) }
    val system = vm.backend as? SystemBackend
    verifyPackage?.let { pkg -> if (system != null) VerifyArchiveDialog(system, pkg, vm.userId) { verifyPackage = null } }
    var confirmDelete by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    if (confirmDelete) DeleteDialog(vm, onDismiss = { confirmDelete = false }) { message ->
        confirmDelete = false
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
    }

    // The size of what is picked for backing up, once the picking pauses
    if (tab == Tab.APPS || tab == Tab.PHONE_DATA) {
        val picked = vm.selectedApps.toList()
        LaunchedEffect(picked) {
            delay(400)
            if (picked.isNotEmpty()) vm.measureSelection(Flow.BACKUP)
        }
    }
    LaunchedEffect(tab) { if (tab == Tab.BACKUPS) vm.refreshShare() }
    // A scheduled run finished while the app was open: its backups and history are new
    val runs = ScheduledRun.resultVersion
    LaunchedEffect(runs) { if (runs > 0) { vm.refresh(); vm.refreshShare() } }

    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                when {
                    tab == Tab.HOME -> Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { app.plait.design.PlaitAppTitle("Backup") }
                        PlaitActionTile(PlaitIcon.Settings, "Settings", actions.onSettings)
                    }
                    selectingBackups -> SelectionTitle(vm) { verifyPackage = it }
                    else -> PlaitSectionTitle(tab.label, "Backup") { PlaitActionTile(PlaitIcon.Settings, "Settings", actions.onSettings) }
                }
                when (tab) {
                    Tab.APPS -> {
                        PlaitSearchField(vm.query, { vm.query = it }, "Search for name or package…", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        AppChips(vm) { sortSheet = true }
                    }
                    Tab.BACKUPS -> {
                        PlaitSearchField(vm.query, { vm.query = it }, "Search backups…", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        BackupChips(vm) { sortSheet = true }
                        if (vm.shareLoading) PlaitProgressBar(null)
                    }
                    else -> {}
                }
            }
        },
        bottomBar = {
            Column {
                when (tab) {
                    Tab.HOME -> HomeStrip(vm, actions)
                    Tab.APPS, Tab.PHONE_DATA -> if (vm.selectedApps.isNotEmpty()) BackUpStrip(vm, actions.onBackUp)
                    Tab.BACKUPS -> {}
                }
                if (selectingBackups) BackupActionBar(vm, actions, onVerify = { verifyPackage = it }, onDelete = {
                    vm.selectedForDelete.clear()
                    vm.selectedForDelete.addAll(vm.selectedArchives)
                    if (!vm.deleting) confirmDelete = true
                })
                else PlaitNavigationBar {
                    Tab.entries.forEach { t -> PlaitNavItem(t == tab, { actions.onTab(t) }, t.icon, t.label) }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.HOME -> HomeContent(vm, grantVersion, actions)
                Tab.APPS -> AppsList(vm)
                Tab.PHONE_DATA -> PhoneDataList(vm)
                Tab.BACKUPS -> BackupsList(vm)
            }
        }
    }
}

// ------------------------------------------------------------------ Apps

@Composable
private fun AppChips(vm: BackupViewModel, onSort: () -> Unit) {
    PlaitChipStrip(40.dp, trailing = { PlaitStripIcon(PlaitIcon.Sort, "Sort", onSort) }) {
        PlaitStripChip("All", vm.showWithBackup && vm.showWithoutBackup) { vm.showWithBackup = true; vm.showWithoutBackup = true }
        PlaitStripChip("Backed up", vm.showWithBackup && !vm.showWithoutBackup) { vm.showWithBackup = true; vm.showWithoutBackup = false }
        PlaitStripChip("Not backed up", !vm.showWithBackup && vm.showWithoutBackup) { vm.showWithBackup = false; vm.showWithoutBackup = true }
        PlaitStripChip("System apps", vm.showSystem) { vm.showSystem = !vm.showSystem }
    }
}

@Composable
private fun AppsList(vm: BackupViewModel) {
    val rows = vm.visibleApps().map { it.packageName }
    val picked = vm.selectedApps.count { Personal.of(it) == null }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
        item(key = "label") {
            ListLabel("$picked picked · ${rows.size} apps", if (rows.isEmpty()) null else if (vm.selectedApps.containsAll(rows)) "Clear" else "Pick all") {
                if (vm.selectedApps.containsAll(rows)) vm.selectedApps.removeAll(rows.toSet())
                else rows.forEach { if (it !in vm.selectedApps) vm.selectedApps.add(it) }
            }
        }
        if (rows.isEmpty()) item(key = "empty") { PlaitEmptyState(PlaitIcon.Apps, "No apps match", text = "Try another filter or search.") }
        itemsIndexed(rows, key = { _, pkg -> pkg }) { i, pkg ->
            val local = vm.archive(pkg)
            val remote = vm.shareArchive(pkg)
            val sub = when {
                local != null && remote != null -> "Backed up on the phone and the share · ${formatSize(local.sizeBytes)}"
                local != null -> "Backed up · ${formatSize(local.sizeBytes)}"
                remote != null -> "Backed up on the share · ${formatSize(remote.sizeBytes)}"
                else -> "Not backed up"
            }
            SelectRow(vm, pkg, sub, pkg in vm.selectedApps, i, rows.lastIndex,
                badge = { ModeChip(vm.mode(pkg)) { vm.cycleMode(pkg) } }) { toggle(vm.selectedApps, pkg) }
        }
    }
}

@Composable
private fun PhoneDataList(vm: BackupViewModel) {
    if (!vm.backend.supportsPersonal) {
        PlaitEmptyState(PlaitIcon.Contacts, "Phone data needs PlaitOS's backup service",
            text = "Call log, messages and contacts are backed up by the system, which this phone does not have.")
        return
    }
    val rows = Personal.entries.map { it.target }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
        item(key = "label") {
            ListLabel("Call log, messages and contacts", if (vm.selectedApps.containsAll(rows)) "Clear" else "Pick all") {
                if (vm.selectedApps.containsAll(rows)) vm.selectedApps.removeAll(rows.toSet())
                else rows.forEach { if (it !in vm.selectedApps) vm.selectedApps.add(it) }
            }
        }
        itemsIndexed(rows, key = { _, pkg -> pkg }) { i, pkg ->
            val backup = vm.anyArchive(pkg)
            val sub = if (backup == null) "Not backed up" else "Backed up · ${formatSize(backup.sizeBytes)}" + where(vm, pkg)
            SelectRow(vm, pkg, sub, pkg in vm.selectedApps, i, rows.lastIndex) { toggle(vm.selectedApps, pkg) }
        }
    }
}

private fun where(vm: BackupViewModel, pkg: String) = when {
    vm.archive(pkg) != null && vm.shareArchive(pkg) != null -> " · phone and share"
    vm.shareArchive(pkg) != null -> " · on the share"
    else -> ""
}

/** The size and count of what is picked, and Back up. */
@Composable
private fun BackUpStrip(vm: BackupViewModel, onBackUp: () -> Unit) {
    val apps = vm.selectedApps.count { Personal.of(it) == null }
    val personal = vm.selectedApps.size - apps
    PlaitBottomStrip {
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(
                if (apps > 0) "$apps app${if (apps == 1) "" else "s"}" else null,
                if (personal > 0) "phone data" else null,
            ).joinToString(" · "), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (apps == 0) "Encrypted" else vm.selectionBytes?.let { (if (vm.selectionIsMinimum) "At least " else "About ") + formatSize(it) + " · encrypted" } ?: "Measuring…",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
        PlaitFilledButton(onBackUp, Modifier.heightIn(min = 48.dp), enabled = !vm.archiveOperationBusy) {
            PlaitIcon(PlaitIcon.Backup, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Back up")
        }
    }
}

// ------------------------------------------------------------------ Backups

@Composable
private fun BackupChips(vm: BackupViewModel, onSort: () -> Unit) {
    PlaitChipStrip(40.dp, trailing = { PlaitStripIcon(PlaitIcon.Sort, "Sort", onSort) }) {
        PlaitStripChip("All", vm.where == Where.ALL) { vm.where = Where.ALL }
        PlaitStripChip("On this phone", vm.where == Where.PHONE) { vm.where = Where.PHONE }
        if (vm.shareSet) PlaitStripChip("On the share", vm.where == Where.SHARE) { vm.where = Where.SHARE }
        PlaitStripChip("Not installed", !vm.showInstalled) {
            if (vm.showInstalled) { vm.showInstalled = false; vm.showNotInstalled = true } else vm.showInstalled = true
        }
        PlaitStripChip("System apps", vm.showSystem) { vm.showSystem = !vm.showSystem }
    }
}

@Composable
private fun BackupsList(vm: BackupViewModel) {
    val visible = vm.visibleArchives()
    val (personal, apps) = visible.map { it.packageName }.partition { Personal.of(it) != null }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
        if (vm.shareSet && vm.shareProblem != null) item(key = "share-problem") {
            NoticeCard(Tone.Warning, Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("The network share can't be reached", style = MaterialTheme.typography.titleSmall)
                    Text(vm.shareProblem.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    PlaitTextButton("Try again", { vm.refreshShare() }, flush = true)
                }
            }
        }
        if (visible.isEmpty()) item(key = "empty") {
            PlaitEmptyState(
                PlaitIcon.Archive,
                when {
                    vm.archives.isNotEmpty() || vm.shareArchives.isNotEmpty() -> "No backups match"
                    vm.backendProblem != null -> if (vm.backend.needsRoot) "Root is needed to read backups" else "The backup service is not ready"
                    else -> "No backups yet"
                },
                text = if (vm.archives.isEmpty() && vm.shareArchives.isEmpty()) "Back up apps from Apps, or phone data from Phone data." else null,
            )
        }
        group("Phone data", personal, vm)
        group("Apps", apps, vm)
    }
}

private fun LazyListScope.group(title: String, rows: List<String>, vm: BackupViewModel) {
    if (rows.isEmpty()) return
    item(key = "label-$title") { ListLabel(title) }
    itemsIndexed(rows, key = { _, pkg -> "backup-$pkg" }) { i, pkg ->
        val backup = vm.anyArchive(pkg)
        val installed = Personal.of(pkg) != null || vm.appInfo(pkg) != null
        val sub = listOfNotNull(backup?.let { formatSize(it.sizeBytes) },
            if (Personal.of(pkg) == null) (if (installed) "installed" else "not installed") else null).joinToString(" · ")
        SelectRow(vm, pkg, sub, pkg in vm.selectedArchives, i, rows.lastIndex,
            badge = { LocationChip(vm, pkg) }) { toggle(vm.selectedArchives, pkg) }
    }
}

/** Where a backup is, once a share is set up: the phone, the share, or both. */
@Composable
private fun LocationChip(vm: BackupViewModel, pkg: String) {
    if (!vm.shareSet) return
    val phone = vm.archive(pkg) != null
    val share = vm.shareArchive(pkg) != null
    when {
        phone && share -> StateChip("Phone + share", Tone.Success)
        share -> StateChip("On share", Tone.Accent)
        else -> StateChip("On phone", Tone.Neutral)
    }
}

/** "3 selected · 1.2 GB" and the rare actions, while backups are picked. */
@Composable
private fun SelectionTitle(vm: BackupViewModel, onVerify: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val size = vm.selectedArchives.sumOf { vm.anyArchive(it)?.sizeBytes ?: 0L }
    Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${vm.selectedArchives.size} selected", style = MaterialTheme.typography.headlineSmall)
        Text(formatSize(size), Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            PlaitActionTile(PlaitIcon.MoreVert, "More", { menu = true })
            PlaitMenu(menu, { menu = false }) {
                val rows = vm.visibleArchives().map { it.packageName }
                PlaitMenuItem("Select all", onClick = { rows.forEach { if (it !in vm.selectedArchives) vm.selectedArchives.add(it) }; menu = false })
                AppMode.entries.forEach { m ->
                    PlaitMenuItem("Restore ${m.label.lowercase()}", onClick = { vm.selectedArchives.forEach { vm.modes[it] = m }; menu = false })
                }
            }
        }
    }
}

/** While backups are picked the bar holds their actions: close, verify, copy to the share, delete, and restore (the main one). */
@Composable
private fun BackupActionBar(vm: BackupViewModel, actions: MainActions, onVerify: (String) -> Unit, onDelete: () -> Unit) {
    val busy = vm.archiveOperationBusy
    val single = vm.selectedArchives.singleOrNull()
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).navigationBarsPadding().height(80.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaitActionTile(PlaitIcon.Close, "Clear selection", { vm.selectedArchives.clear() })
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
            if (vm.backend is SystemBackend) PlaitActionTile(PlaitIcon.Verified, "Verify backup", { single?.let(onVerify) },
                enabled = single != null && vm.archive(single) != null && !busy)
            if (vm.shareSet) PlaitActionTile(PlaitIcon.Upload, "Copy to the share", actions.onCopy,
                enabled = !busy && vm.selectedArchives.any { vm.archive(it) != null })
            PlaitActionTile(PlaitIcon.Delete, "Delete", onDelete, enabled = !busy)
        }
        PlaitActionTile(PlaitIcon.Restore, "Restore", actions.onRestore, main = true, enabled = !busy)
    }
}

// ------------------------------------------------------------------ rows

@Composable
private fun ListLabel(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel(text, Modifier.weight(1f))
        if (action != null) PlaitTextButton(action, onAction)
    }
}

private fun toggle(list: MutableList<String>, pkg: String) {
    if (pkg in list) list.remove(pkg) else list.add(pkg)
}

/** A row to pick: the app's icon, its name and a line about its backup, an optional badge, and the checkbox. */
@Composable
private fun SelectRow(
    vm: BackupViewModel, pkg: String, subtitle: String, checked: Boolean, index: Int, lastIndex: Int,
    badge: @Composable () -> Unit = {}, onToggle: () -> Unit,
) {
    PlaitGroupedRow(index, lastIndex, inset = 70.dp, selected = checked) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onToggle).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(pkg, vm, 40.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(vm.label(pkg), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            badge()
            PlaitCheckbox(checked, { onToggle() })
        }
    }
}

/** What an app's backup keeps (APK and data, APK only, data only); tap to switch. */
@Composable
private fun ModeChip(mode: AppMode, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(
            when (mode) { AppMode.FULL -> "APK + data"; AppMode.APK -> "APK only"; AppMode.DATA -> "Data only" },
            Modifier.background(c.surfaceContainerHighest, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium, color = if (mode == AppMode.FULL) c.onSurfaceVariant else PlaitThemeWarning(),
        )
    }
}

@Composable
private fun PlaitThemeWarning() = app.plait.design.PlaitTheme.extras.warning

/** Call log, messages and contacts are not apps: their own icon. */
@Composable
fun PersonalIcon(kind: Personal, size: androidx.compose.ui.unit.Dp) {
    val icon = when (kind) {
        Personal.CALL_LOG -> PlaitIcon.Call
        Personal.SMS -> PlaitIcon.Sms
        Personal.MMS -> PlaitIcon.Mms
        Personal.CONTACTS -> PlaitIcon.Contacts
    }
    TonalTile(icon, size = size, shape = CircleShape)
}

// ------------------------------------------------------------------ sheets and dialogs

/** How the list is sorted: by name, installation time or size, either way round (tap the chosen one again to flip it). */
@Composable
private fun SortSheet(vm: BackupViewModel, flow: Flow, onDismiss: () -> Unit) {
    PlaitSheet(onDismiss, title = "Sort") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            AppSort.entries.forEach { s ->
                val label = if (flow != Flow.BACKUP && s == AppSort.DATA_SIZE) "Backup size" else s.label
                PlaitChoiceRow(label, vm.sort == s, { vm.chooseSort(s) }, radio = true,
                    subtitle = if (vm.sort == s) (if (vm.sortAscending) "Ascending · tap to reverse" else "Descending · tap to reverse") else null)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun VerifyArchiveDialog(system: SystemBackend, pkg: String, userId: Int, dismiss: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var passphrase by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val verify: () -> Unit = {
        val typed = passphrase.takeIf { it.isNotEmpty() }?.toCharArray()
        passphrase = ""
        result = null
        checking = true
        scope.launch {
            try {
                result = withContext(Dispatchers.IO) {
                    try {
                        system.verifyStoredArchive(pkg, userId, typed) { ensureActive() }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: javax.crypto.BadPaddingException) {
                        "The passphrase is incorrect or the archive was changed."
                    } catch (e: Exception) {
                        if (e.message?.startsWith("no key") == true) {
                            "Enter the passphrase used to make this backup."
                        } else {
                            "Could not verify archive: ${e.message ?: "Read failed"}"
                        }
                    }
                }
            } finally {
                typed?.fill('\u0000')
                checking = false
            }
        }
    }
    PlaitDialog(
        title = "Verify backup",
        onDismissRequest = { if (!checking) dismiss() },
        confirmButton = { PlaitTextButton("Verify", verify, enabled = !checking) },
        dismissButton = { PlaitTextButton("Close", dismiss, enabled = !checking) },
    ) {
        result?.let { Text(it) }
        if (checking) Text("Checking archive…")
        else PlaitTextField(
            passphrase, { passphrase = it }, "Archive passphrase (optional)",
            keyboardOptions = PassphraseKeyboard,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        )
    }
}

/**
 * Confirms deleting the selected backups: names them (the first few), says how much space comes back and where from
 * (the phone, the share or both), and that only the backups go, not the apps or their data on the phone. Stays up,
 * disabled, while the delete runs.
 */
@Composable
private fun DeleteDialog(vm: BackupViewModel, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val picked = vm.selectedForDelete.toList()
    val size = picked.sumOf { vm.anyArchive(it)?.sizeBytes ?: 0L }
    val names = picked.take(5).map { vm.label(it) }
    val more = picked.size - names.size
    val onShare = picked.any { vm.shareArchive(it) != null }
    val onPhone = picked.any { vm.archive(it) != null }
    val from = when {
        onShare && onPhone -> "from this phone and the network share"
        onShare -> "from the network share"
        else -> "from this phone"
    }
    PlaitDialog(
        title = if (picked.size == 1) "Delete this backup?" else "Delete ${picked.size} backups?",
        onDismissRequest = { if (!vm.deleting) onDismiss() },
        confirmButton = {
            PlaitTextButton(if (vm.deleting) "Deleting…" else "Delete", { vm.deleteSelected(onDone) }, enabled = !vm.deleting, destructive = true)
        },
        dismissButton = { PlaitTextButton("Cancel", onDismiss, enabled = !vm.deleting) },
    ) {
        Text(names.joinToString("\n") + if (more > 0) "\nand $more more" else "", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Frees ${formatSize(size)} $from. The backups are removed for good; the apps and their data on this phone are not touched.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
