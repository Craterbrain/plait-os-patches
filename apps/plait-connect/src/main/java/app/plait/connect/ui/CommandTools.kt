/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.plait.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.kde.kdeconnect.plugins.runcommand.*
import org.kde.kdeconnect_tp.R

@Composable
internal fun ColumnScope.Commands(
    plugin: RunCommandPlugin, commands: List<CommandInfo>, copy: (CommandInfo) -> Unit,
    pin: ((CommandInfo) -> Unit)?, update: () -> Unit
) {
    val scope = rememberCoroutineScope()
    DisposableEffect(plugin) {
        val callback = RunCommandPlugin.CommandsChangedCallback {
            scope.launch(Dispatchers.Main.immediate) { update() }
        }
        plugin.addCommandsUpdatedCallback(callback)
        onDispose { plugin.removeCommandsUpdatedCallback(callback) }
    }
    val online by plugin.device.isReachableFlow.collectAsStateWithLifecycle()
    var setup by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(online) { if (!online) setup = false }
    val output = commands.isNotEmpty() && plugin.device.canSendPacketType(RunCommandPlugin.PACKET_TYPE_RUNCOMMAND_OUTPUT)
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
        if (output) item { CommandOutput(plugin) }
        if (commands.isEmpty()) item {
            PlaitEmptyState(PlaitIcon.Terminal, stringResource(R.string.addcommand_explanation),
                text = stringResource(if (plugin.canAddCommand()) R.string.add_command_description else R.string.addcommand_explanation2))
        }
        items(commands, key = { it.key }) { command ->
            var expanded by remember { mutableStateOf(false) }
            val haptics = LocalHapticFeedback.current
            val more = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                expanded = true
            }
            PlaitCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = more,
                    onClick = { if (online) plugin.runCommand(command.key) }).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TonalTile(PlaitIcon.Terminal)
                    Column(Modifier.weight(1f)) {
                        Text(command.name, style = MaterialTheme.typography.titleMedium)
                        Text(command.command, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box {
                        PlaitIconButton(PlaitIcon.MoreVert, stringResource(R.string.connect_more), more)
                        PlaitMenu(expanded && online, { expanded = false }) {
                            PlaitMenuItem(stringResource(R.string.copy_url_to_clipboard), { expanded = false; copy(command) }, PlaitIcon.Copy)
                            if (pin != null) PlaitMenuItem(stringResource(R.string.add_to_home_screen),
                                { expanded = false; pin(command) }, PlaitIcon.PushPin)
                        }
                    }
                }
            }
        }
    }
    if (plugin.canAddCommand() && online) {
        PlaitFilledButton({ plugin.sendSetupPacket(); setup = true }, Modifier.fillMaxWidth().padding(16.dp)) {
            Text(stringResource(R.string.add_command))
        }
        if (setup) {
            val close = { setup = false; update() }
            PlaitScrollSheet(close, stringResource(R.string.add_command)) {
                Text(stringResource(R.string.add_command_description))
                PlaitTonalButton(close, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}

@Composable
private fun CommandOutput(plugin: RunCommandPlugin) {
    val output = plugin.output
    val running by plugin.commandRunning
    var stop by remember { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (running) delay(1000)
        stop = running
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(output.size) { if (output.isNotEmpty()) scroll.scrollToItem(output.lastIndex) }
    PlaitCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (output.isEmpty() && !running) {
                Text(stringResource(R.string.runcommand_output_no_output), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.runcommand_output_no_output_desc))
            } else {
                ToolRow {
                    Text(stringResource(R.string.tool_output), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (stop) PlaitActionTile(PlaitIcon.Stop, stringResource(R.string.runcommand_stop), plugin::sendStop)
                    if (output.isNotEmpty()) PlaitIconButton(PlaitIcon.Delete, stringResource(R.string.runcommand_clear_output), plugin::clearOutput)
                }
                SelectionContainer {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 230.dp), state = scroll) {
                        items(output) { line ->
                            Text(line.string, style = if (line.isCommand) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                                color = when (line.commandStatus) {
                                    RunCommandStatus.COMMAND_FAILED, RunCommandStatus.STDERR -> MaterialTheme.colorScheme.error
                                    RunCommandStatus.COMMAND_SUCCESSFUL -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurface
                                })
                        }
                    }
                }
            }
        }
    }
}
