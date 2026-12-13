package app.plait.backup

import android.provider.DocumentsContract
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.plait.design.PlaitChoiceRow
import app.plait.design.PlaitTextButton
import app.plait.design.PlaitTextField
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(vm: BackupViewModel, onBack: () -> Unit) {
    Scaffold(topBar = { BackTopBar("History", onBack) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            if (vm.history.isEmpty()) item { Text("Nothing yet", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(vm.history) { e ->
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Text("${e.flow.title}: ${e.ok} of ${e.total} apps", style = MaterialTheme.typography.titleMedium,
                        color = if (e.ok == e.total) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                    Text(DateFormat.format("MMM d yyyy h:mm a", e.at).toString(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(e.apps.joinToString { vm.label(it) }, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: BackupViewModel, grantVersion: Int, onBack: () -> Unit, onStandingGrant: () -> Unit, onChooseShare: () -> Unit) {
    val context = LocalContext.current
    val standing = remember(grantVersion) { Grants.hasStanding(context, GrantToken.SCOPE_BACKUP) }
    Scaffold(topBar = { BackTopBar("Settings", onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp),
        ) {
            Section("Backend")
            Text(vm.backend.name, style = MaterialTheme.typography.titleMedium)
            Text(vm.backendProblem ?: "Ready.", style = MaterialTheme.typography.bodyMedium,
                color = if (vm.backendProblem == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            if (vm.backendProblem != null) PlaitTextButton("Try root again", { vm.refresh() })

            Section("Backup folder")
            FolderSection(vm)

            Section("Schedule")
            ScheduleSection(vm, grantVersion, onStandingGrant)

            Section("Network share")
            ShareSection(vm, onChooseShare)

            Section("Import call log and messages")
            ImportSection(vm)

            Section("Installer for restored apps")
            InstallerSection(vm)

            Section("Encryption")
            PassphraseSection(vm)

            Section("Grants")
            when {
                !Grants.brokerInstalled(context) -> Text("Broker is not installed, so no grants can be issued.", color = MaterialTheme.colorScheme.error)
                standing -> Text("Standing backup grant held. Revoke it in Broker > Settings > Signed grants.", style = MaterialTheme.typography.bodyMedium)
                else -> {
                    Text("Each backup asks Broker for a one-off grant.", style = MaterialTheme.typography.bodyMedium)
                    PlaitTextButton("Allow backups without asking", onStandingGrant)
                }
            }
            Text("Restores always ask.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Scheduled backups (see [BackupSchedule]): on or off, the time, every day or once a week, only while charging, and
 * whether the share copy waits for Wi-Fi. Says plainly when the standing grant is missing, since nothing runs without it.
 */
@Composable
private fun ScheduleSection(vm: BackupViewModel, grantVersion: Int, onStandingGrant: () -> Unit) {
    val context = LocalContext.current
    val s = vm.schedule
    val standing = remember(grantVersion) { Grants.hasStanding(context, GrantToken.SCOPE_BACKUP) }
    var pickTime by remember { mutableStateOf(false) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Text("Backs up again every app that has a backup, and the phone data, then copies them to the network share if one is set up.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingSwitch("Back up automatically", if (s.enabled) scheduleSummary(s) else "Off", s.enabled) { on ->
        if (on && android.os.Build.VERSION.SDK_INT >= 33) notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        vm.chooseSchedule(s.copy(enabled = on))
    }
    if (!s.enabled) return
    if (!standing) {
        Text("Scheduled backups need Broker's standing grant: nobody is there to approve one at night.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        PlaitTextButton("Allow backups without asking", onStandingGrant, flush = true)
    }
    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Time", style = MaterialTheme.typography.bodyLarge)
            Text(timeLabel(context, s.hour, s.minute), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PlaitTextButton("Change", { pickTime = true })
    }
    app.plait.design.PlaitSegmented(listOf("Every day", "Once a week"), if (s.weekday == null) 0 else 1, { i ->
        vm.chooseSchedule(s.copy(weekday = if (i == 0) null else (s.weekday ?: java.time.DayOfWeek.SUNDAY)))
    }, Modifier.padding(vertical = 8.dp))
    if (s.weekday != null) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            java.time.DayOfWeek.entries.forEach { d ->
                app.plait.design.PlaitFilterChip(d.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()),
                    s.weekday == d, { vm.chooseSchedule(s.copy(weekday = d)) })
            }
        }
    }
    SettingSwitch("Only while charging", "If it isn't charging at the time, it waits up to ${BackupSchedule.WINDOW_HOURS} hours", s.requireCharging) {
        vm.chooseSchedule(s.copy(requireCharging = it))
    }
    if (vm.shareSet) SettingSwitch("Copy to the share only on Wi-Fi", "On mobile data the backup stays on the phone", s.shareOnUnmetered) {
        vm.chooseSchedule(s.copy(shareOnUnmetered = it))
    }
    vm.lastScheduledResult()?.let { (at, text) ->
        Text("Last run ${DateFormat.format("MMM d, h:mm a", at)}: $text", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (pickTime) TimeDialog(s.hour, s.minute, onDismiss = { pickTime = false }) { h, m ->
        pickTime = false
        vm.chooseSchedule(s.copy(hour = h, minute = m))
    }
}

/** "Every day at 2:00 AM, while charging" */
fun scheduleSummary(s: BackupSchedule.Settings): String {
    val day = s.weekday?.let { "Every ${it.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())}" } ?: "Every day"
    val time = java.time.LocalTime.of(s.hour, s.minute).format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
    return "$day at $time" + if (s.requireCharging) ", while charging" else ""
}

private fun timeLabel(context: android.content.Context, hour: Int, minute: Int): String {
    val c = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, minute) }
    return DateFormat.getTimeFormat(context).format(c.time)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(hour: Int, minute: Int, onDismiss: () -> Unit, onPick: (Int, Int) -> Unit) {
    val context = LocalContext.current
    val state = androidx.compose.material3.rememberTimePickerState(hour, minute, DateFormat.is24HourFormat(context))
    app.plait.design.PlaitDialog(
        title = "Back up at",
        onDismissRequest = onDismiss,
        confirmButton = { PlaitTextButton("Set time", { onPick(state.hour, state.minute) }) },
        dismissButton = { PlaitTextButton("Cancel", onDismiss) },
    ) {
        androidx.compose.material3.TimePicker(state)
    }
}

/**
 * The share that keeps a copy of the backups (see [ShareTarget]): which folder, whether new backups are copied there,
 * and choosing another or none.
 */
@Composable
private fun ShareSection(vm: BackupViewModel, onChooseShare: () -> Unit) {
    if (!vm.shareSet) {
        Text("Keep a copy of every backup on a computer, NAS or server. Add the server in Network shares, then choose a folder on it here.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        PlaitTextButton("Choose a share folder", onChooseShare, flush = true, enabled = !vm.archiveOperationBusy)
        return
    }
    Text(vm.shareLabel ?: "Network share", style = MaterialTheme.typography.titleMedium)
    Text(
        vm.shareProblem ?: "${vm.shareArchives.count { it.userId == vm.userId }} backups there. Backups are made on the phone first, then copied; " +
            "a backup that is only on the share is copied back before it is restored.",
        style = MaterialTheme.typography.bodyMedium,
        color = if (vm.shareProblem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SettingSwitch("Copy new backups to the share", "Each backup goes to the share as soon as it is made", vm.shareCopyAfterBackup) {
        vm.chooseCopyAfterBackup(it)
    }
    PlaitTextButton("Choose another folder", onChooseShare, flush = true, enabled = !vm.archiveOperationBusy)
    PlaitTextButton("Stop using this share", { vm.forgetShare() }, flush = true, enabled = !vm.archiveOperationBusy)
    Text("Stopping leaves the backups on the share where they are.", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What a restored app shows under "Installed from", and who updates it. Only a record: nothing is downloaded from a store. */
@Composable
private fun InstallerSection(vm: BackupViewModel) {
    InstallerChoice.entries.forEach { c ->
        PlaitChoiceRow(c.label, vm.installerChoice == c, { vm.chooseInstaller(c) }, subtitle = c.detail, radio = true)
    }
}

/** Files from SMS Backup & Restore (calls-*.xml, sms-*.xml) become phone-data archives, restorable like any other. */
@Composable
private fun ImportSection(vm: BackupViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.importSmsBackupFiles(uris) }
    Text(
        "Choose the XML files SMS Backup & Restore wrote (calls-….xml, sms-….xml). They are turned into encrypted backups here, " +
            "replacing any call log, text or picture message backup already in the folder; then restore them from Restore.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (vm.importing) Text("Importing… large files take a few minutes", Modifier.padding(vertical = 8.dp))
    vm.importLog.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    PlaitTextButton("Choose files", { picker.launch(arrayOf("text/xml", "application/xml", "*/*")) },
        enabled = !vm.archiveOperationBusy && vm.hasPassphrase)
    if (!vm.hasPassphrase) Text("Set an encryption passphrase first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** Where archives are written and restored from: one folder for both, chosen with the system folder picker. */
@Composable
private fun FolderSection(vm: BackupViewModel) {
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val path = runCatching {
                BackupFolder.fromTreeDocumentId(
                    DocumentsContract.getTreeDocumentId(uri), android.os.Environment.getExternalStorageDirectory().path,
                )
            }.getOrNull()
            scope.launch { problem = if (path == null) "Could not read that folder" else vm.chooseFolder(path) }
        }
    }
    Text(vm.backupDir, style = MaterialTheme.typography.titleMedium)
    Text(
        "Backups are written here and restores read from here. Archives made in another folder stay where they are: choose that folder to restore them. " +
            "Folder names may use letters, numbers, dot, dash and underscore.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    androidx.compose.foundation.layout.Row {
        PlaitTextButton("Choose folder", { problem = null; picker.launch(null) }, enabled = !vm.archiveOperationBusy)
        if (!BackupFolder.isDefault) PlaitTextButton("Use the default", { scope.launch { problem = vm.chooseFolder(null) } }, enabled = !vm.archiveOperationBusy)
    }
}

@Composable
private fun PassphraseSection(vm: BackupViewModel) {
    var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(!vm.hasPassphrase) }
    var first by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var second by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val hidden = androidx.compose.ui.text.input.PasswordVisualTransformation()
    Text(
        if (vm.hasPassphrase) "Backups are encrypted with your passphrase. Restoring on another phone needs only the archive folder and the passphrase. If you forget it, the backups cannot be recovered by anyone."
        else "Backups are always encrypted. Pick a passphrase you will remember: it is the only way to restore them, on this phone or another.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (vm.passphraseBusy) {
        Text("Deriving the key…", Modifier.padding(vertical = 8.dp))
    } else if (editing) {
        PlaitTextField(first, { first = it }, "Passphrase", Modifier.padding(top = 8.dp),
            visualTransformation = hidden, keyboardOptions = PassphraseKeyboard)
        PlaitTextField(second, { second = it }, "Repeat it", Modifier.padding(top = 8.dp),
            visualTransformation = hidden, keyboardOptions = PassphraseKeyboard)
        val problem = when {
            first.length < 8 -> "At least 8 characters"
            first != second -> "The two entries differ"
            else -> null
        }
        if (first.isNotEmpty() && problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        PlaitTextButton(if (vm.hasPassphrase) "Change passphrase" else "Set passphrase",
            { vm.setPassphrase(first); first = ""; second = ""; editing = false }, enabled = problem == null)
        if (vm.hasPassphrase) PlaitTextButton("Cancel", { editing = false; first = ""; second = "" })
    } else {
        androidx.compose.foundation.layout.Row {
            PlaitTextButton("Change passphrase", { editing = true })
            PlaitTextButton("Forget on this phone", { vm.forgetPassphrase(); editing = true }, destructive = true)
        }
        Text("Changing it only affects new backups; older ones keep their passphrase.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        PassphraseCheck(vm)
    }
}

/** Type the passphrase to make sure you know it (before wiping the phone, say): compared with the key backups use. */
@Composable
private fun PassphraseCheck(vm: BackupViewModel) {
    var attempt by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    PlaitTextField(
        attempt, { attempt = it; vm.clearPassphraseCheck() }, "Check your passphrase", Modifier.padding(top = 12.dp),
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), keyboardOptions = PassphraseKeyboard,
    )
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        PlaitTextButton("Check", { vm.checkPassphrase(attempt) }, enabled = attempt.isNotEmpty() && !vm.passphraseChecking)
        when {
            vm.passphraseChecking -> Text("Checking…", style = MaterialTheme.typography.bodyMedium)
            vm.passphraseCheck == true -> Text("Correct: this passphrase restores your backups", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary)
            vm.passphraseCheck == false -> Text("Does not match", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error)
        }
    }
}
