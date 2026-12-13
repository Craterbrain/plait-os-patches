package app.plait.backup

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.plait.design.NoticeCard
import app.plait.design.PlaitActionChip
import app.plait.design.PlaitBottomStrip
import app.plait.design.PlaitCard
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitIcon
import app.plait.design.PlaitProgressBar
import app.plait.design.PlaitTextButton
import app.plait.design.SectionLabel
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow
import app.plait.design.StateChip
import app.plait.design.TonalTile
import app.plait.design.Tone

/** Home: the state of the backups first, then the share and the Broker session, then the latest runs. */
@Composable
fun HomeContent(vm: BackupViewModel, grantVersion: Int, actions: MainActions) {
    // Back from Settings (All files access granted, ...): check the backend again
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && vm.backend is SystemBackend &&
                vm.backendProblem != null) vm.refresh()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val (used, total) = vm.storage()
    // Re-read when a grant changes, and once a minute so an expired session drops off
    val tick = androidx.compose.runtime.produceState(0L) { while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(60_000) } }
    val until = androidx.compose.runtime.remember(grantVersion, tick.value) { Grants.sessionUntil(context) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        if (vm.backendProblem != null) {
            NoticeCard(Tone.Danger, Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(vm.backendProblem ?: "", style = MaterialTheme.typography.bodyMedium)
                    PlaitTextButton("Retry", { vm.refresh() }, flush = true)
                    if (vm.backend is SystemBackend && !android.os.Environment.isExternalStorageManager()) {
                        PlaitTextButton("Allow all files access", {
                            context.startActivity(android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                "package:${context.packageName}".toUri(),
                            ))
                        }, flush = true)
                    }
                }
            }
        }
        StatusCard(
            lastBackup = vm.lastBackup(), backups = vm.archives.count { it.userId == vm.userId }, backupsBytes = vm.backupsBytes(),
            encrypted = vm.hasPassphrase, onShare = vm.shareSet, used = used, total = total,
        )

        SectionLabel("Schedule")
        SettingsGroup(sidePadding = 0.dp) {
            row { ScheduleRow(vm, grantVersion, actions.onSettings) }
        }

        SectionLabel("Network share")
        SettingsGroup(sidePadding = 0.dp) {
            row {
                if (vm.shareSet) SettingsRow(
                    vm.shareLabel ?: "Network share",
                    subtitle = when {
                        vm.shareProblem != null -> vm.shareProblem
                        vm.shareLoading && vm.shareArchives.isEmpty() -> "Looking for backups…"
                        else -> "${vm.shareArchives.count { it.userId == vm.userId }} backups · " +
                            if (vm.shareCopyAfterBackup) "new backups are copied here" else "copied by hand"
                    },
                    icon = PlaitIcon.FolderShared, onClick = actions.onSettings,
                ) else SettingsRow(
                    "Add a network share",
                    subtitle = "Keep a copy of each backup on a computer or NAS, from Network shares",
                    icon = PlaitIcon.FolderShared, onClick = actions.onChooseShare,
                )
            }
        }

        SectionLabel("Broker")
        SettingsGroup(sidePadding = 0.dp) {
            row { SessionRow(until, actions.onStartSession, actions.onEndSession) }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Recent", Modifier.weight(1f))
            if (vm.history.isNotEmpty()) PlaitTextButton("History", actions.onHistory)
        }
        if (vm.history.isEmpty()) {
            Text("Nothing has run yet.", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else SettingsGroup(sidePadding = 0.dp) {
            vm.history.take(3).forEach { e ->
                row {
                    SettingsRow(
                        "${e.flow.title}: ${e.ok} of ${e.total}",
                        subtitle = DateFormat.format("MMM d, h:mm a", e.at).toString() + " · " + e.apps.take(3).joinToString { vm.label(it) } +
                            if (e.apps.size > 3) " and ${e.apps.size - 3} more" else "",
                        icon = when {
                            e.ok < e.total -> PlaitIcon.Warning
                            e.flow == Flow.RESTORE -> PlaitIcon.Restore
                            e.flow == Flow.COPY -> PlaitIcon.Upload
                            e.flow == Flow.DELETE -> PlaitIcon.Delete
                            else -> PlaitIcon.CheckCircle
                        },
                        onClick = actions.onHistory,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** When the last backup ran, how many there are and where, and the phone's storage. */
@Composable
internal fun StatusCard(lastBackup: Long, backups: Int, backupsBytes: Long, encrypted: Boolean, onShare: Boolean, used: Long, total: Long) {
    PlaitCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TonalTile(PlaitIcon.Archive)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(lastBackupTitle(lastBackup), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (backups == 0) "No backups on this phone yet" else "$backups backup${if (backups == 1) "" else "s"} · ${formatSize(backupsBytes)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (encrypted) StateChip("Encrypted", Tone.Success) else StateChip("No passphrase yet", Tone.Warning)
                StateChip("On this phone", Tone.Neutral)
                if (onShare) StateChip("On the share", Tone.Accent)
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Text("Storage", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${formatSize(used)} of ${formatSize(total)}", style = MaterialTheme.typography.bodyMedium)
            }
            PlaitProgressBar(if (total > 0) used / total.toFloat() else 0f, Modifier.padding(top = 6.dp))
        }
    }
}

private fun lastBackupTitle(at: Long): String {
    if (at == 0L) return "Not backed up yet"
    val days = ((System.currentTimeMillis() - at) / 86_400_000L).toInt()
    val time = DateFormat.format("h:mm a", at)
    return when {
        android.text.format.DateUtils.isToday(at) -> "Backed up today, $time"
        android.text.format.DateUtils.isToday(at + 86_400_000L) -> "Backed up yesterday, $time"
        days < 7 -> "Backed up ${DateFormat.format("EEEE", at)}"
        else -> "Backed up ${DateFormat.format("MMM d", at)}"
    }
}

/** When the next scheduled backup is, and how the last one went; a scheduled run in progress shows here too. */
@Composable
private fun ScheduleRow(vm: BackupViewModel, grantVersion: Int, onSettings: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val s = vm.schedule
    val standing = androidx.compose.runtime.remember(grantVersion) { Grants.hasStanding(context, GrantToken.SCOPE_BACKUP) }
    val version = ScheduledRun.resultVersion
    val last = androidx.compose.runtime.remember(version) { vm.lastScheduledResult() }
    when {
        ScheduledRun.running -> SettingsRow("Backing up now", subtitle = ScheduledRun.progress.ifEmpty { "Scheduled backup" },
            icon = PlaitIcon.Sync, onClick = onSettings)
        !s.enabled -> SettingsRow("Back up on a schedule", subtitle = "Off · for example every night while charging",
            icon = PlaitIcon.Clock, onClick = onSettings)
        else -> {
            val next = vm.nextScheduledRun()
            SettingsRow(
                next?.let { nextLabel(it) } ?: "Scheduled",
                subtitle = when {
                    !standing -> "Won't run: allow backups without asking in Settings"
                    last != null -> "${scheduleSummary(s)} · last: ${last.second}"
                    else -> scheduleSummary(s)
                },
                icon = PlaitIcon.Clock, onClick = onSettings,
            )
        }
    }
}

private fun nextLabel(at: Long): String {
    val time = DateFormat.format("h:mm a", at)
    return when {
        android.text.format.DateUtils.isToday(at) -> "Next: today at $time"
        android.text.format.DateUtils.isToday(at - 86_400_000L) -> "Next: tomorrow at $time"
        else -> "Next: ${DateFormat.format("EEEE", at)} at $time"
    }
}

/** A Broker session lets backups and restores run without asking each time. */
@Composable
private fun SessionRow(until: Long?, onStart: (Int) -> Unit, onEnd: () -> Unit) {
    SettingsRow(
        if (until != null) "Session until ${DateFormat.format("h:mm a", until)}" else "Broker session",
        subtitle = if (until != null) "Backups and restores run without asking" else "Back up and restore without asking",
        icon = PlaitIcon.LockOpen, chevron = false,
        trailing = {
            if (until != null) PlaitTextButton("End", onEnd)
            else Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Grants.SESSION_MINUTES.take(2).forEach { m -> PlaitActionChip(if (m < 60) "$m min" else "${m / 60} h", { onStart(m) }) }
            }
        },
    )
}

/** Home's daily action: back up again everything that has a backup, or, with nothing yet, go and pick apps. */
@Composable
fun HomeStrip(vm: BackupViewModel, actions: MainActions) {
    val again = vm.everythingAgain()
    val apps = again.count { Personal.of(it) == null }
    PlaitBottomStrip {
        Column(Modifier.weight(1f)) {
            Text(
                if (again.isEmpty()) "Nothing picked yet" else "$apps app${if (apps == 1) "" else "s"}" + if (again.size > apps) " · phone data" else "",
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (again.isEmpty()) "Choose what to back up" else "Everything backed up before, again",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
        PlaitFilledButton(
            {
                if (again.isEmpty()) actions.onTab(Tab.APPS)
                else {
                    vm.selectedApps.clear()
                    vm.selectedApps.addAll(again)
                    actions.onBackUp()
                }
            },
            Modifier.heightIn(min = 48.dp), enabled = !vm.archiveOperationBusy,
        ) {
            PlaitIcon(if (again.isEmpty()) PlaitIcon.Apps else PlaitIcon.Backup, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (again.isEmpty()) "Choose apps" else "Back up now")
        }
    }
}
