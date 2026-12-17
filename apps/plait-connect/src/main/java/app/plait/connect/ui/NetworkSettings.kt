/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.plait.design.*
import org.kde.kdeconnect_tp.R
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.kde.kdeconnect.helpers.TrustedNetworkHelper
import org.kde.kdeconnect.ui.compose.screen.customdevices.*

@Composable
internal fun ColumnScope.CustomDevices(model: CustomDevicesViewModel) {
    val state by model.uiState.collectAsStateWithLifecycle()
    var deleted by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(model) {
        model.uiEvents.collect { if (it is UiEvent.ShowUndoSnackbar) deleted = it.deletedHost }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.custom_device_list_help))
        SettingsGroup(sidePadding = 0.dp) {
            for (device in state.devices) row {
                val status = when (val ping = device.pingState) {
                    PingState.Failed -> stringResource(R.string.ping_failed)
                    PingState.InProgress -> stringResource(R.string.ping_in_progress)
                    is PingState.Success -> stringResource(R.string.ping_result, ping.latencyMs)
                }
                SettingsRow(device.host.toString(), subtitle = status, icon = PlaitIcon.Devices,
                    onClick = { model.openEditDialog(device.id) })
            }
        }
    }
    deleted?.let { host ->
        LaunchedEffect(host) { delay(6000); deleted = null }
        PlaitSnackbar(stringResource(R.string.custom_device_deleted), stringResource(R.string.undo),
            { model.restoreDevice(host); deleted = null }, Modifier.padding(horizontal = 16.dp))
    }
    PlaitFilledButton(model::openAddDialog, Modifier.padding(16.dp).fillMaxWidth()) {
        Text(stringResource(R.string.add_device_dialog_title))
    }
    if (state.dialogState == DialogState.Hidden) return
    val editing = state.dialogState as? DialogState.Editing
    PlaitScrollSheet(model::onDialogDismissed,
        if (editing == null) stringResource(R.string.add_device_dialog_title) else "Edit device") {
        var input by rememberSaveable { mutableStateOf(editing?.initialText.orEmpty()) }
        var error by rememberSaveable { mutableIntStateOf(0) }
        PlaitTextField(input, { input = it; error = 0 }, stringResource(R.string.add_device_hint),
            error = if (error != 0) stringResource(error) else null)
        PlaitFilledButton({
            error = when (model.onDialogConfirmed(input)) {
                SaveResult.InvalidHost -> R.string.device_host_invalid
                SaveResult.Duplicate -> R.string.device_host_duplicate
                SaveResult.Success -> 0
            }
        }, Modifier.fillMaxWidth()) { Text("Save") }
        if (editing != null) PlaitTextButton("Delete device", {
            model.onDialogDismissed()
            model.onDeviceDismissed(editing.editId)
        }, Modifier.fillMaxWidth(), destructive = true)
    }
}

@Composable
internal fun ColumnScope.TrustedNetworks(helper: TrustedNetworkHelper) {
    var all by remember { mutableStateOf(helper.allNetworksAllowed) }
    var networks by remember { mutableStateOf(helper.trustedNetworks) }
    var ssid by remember { mutableStateOf<String?>(null) }
    var remove by rememberSaveable { mutableStateOf<String?>(null) }
    var rationale by rememberSaveable { mutableStateOf(false) }
    fun refresh() {
        all = helper.allNetworksAllowed
        ssid = if (all) null else helper.getCurrentSSID()
    }
    LifecycleResumeEffect(helper) { refresh(); onPauseOrDispose {} }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (helper.hasPermissions) helper.allNetworksAllowed = false
        refresh()
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroup(sidePadding = 0.dp) {
            row {
                SwitchRow(stringResource(R.string.allow_all_networks_text), all, {
                    if (!helper.hasPermissions) rationale = true
                    else {
                        helper.allNetworksAllowed = it
                        refresh()
                    }
                }, subtitle = stringResource(R.string.trusted_networks_desc), icon = PlaitIcon.Wifi)
            }
        }
        if (!all) {
            if (networks.isEmpty()) Text(stringResource(R.string.empty_trusted_networks_list_text))
            else SettingsGroup(sidePadding = 0.dp) {
                for (network in networks) row {
                    SettingsRow(network, icon = PlaitIcon.Wifi, onClick = { remove = network },
                        chevron = false, trailing = {
                            PlaitIconButton(PlaitIcon.Delete, stringResource(R.string.connect_remove_network), { remove = network })
                        })
                }
            }
        }
    }
    ssid?.takeUnless { it in networks }?.let { current ->
        PlaitFilledButton({
            networks = networks + current
            helper.trustedNetworks = networks
        }, Modifier.padding(16.dp).fillMaxWidth()) { Text(stringResource(R.string.add_trusted_network, current)) }
    }
    remove?.let { network ->
        PlaitDialog(
            title = stringResource(R.string.connect_remove_network_title, network),
            confirm = stringResource(R.string.connect_remove_network),
            onConfirm = {
                networks = networks - network
                helper.trustedNetworks = networks
                remove = null
            },
            onDismiss = { remove = null },
            dismiss = stringResource(R.string.cancel),
            destructive = true
        ) {}
    }
    if (rationale) PermissionSheet(R.string.location_permission_needed_title, R.string.location_permission_needed_desc,
        { rationale = false }, {
            rationale = false
            permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        })
}
