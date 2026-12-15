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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.plait.design.*
import org.kde.kdeconnect.Device
import org.kde.kdeconnect_tp.R

@Composable
internal fun ColumnScope.PeerPicker(
    devices: List<Device>,
    queueUrls: Boolean = false,
    refreshing: Boolean = false,
    refresh: (() -> Unit)? = null,
    select: (Device) -> Unit,
) {
    val widget = refresh == null
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom)) {
        if (devices.isEmpty()) {
            PlaitEmptyState(PlaitIcon.Devices, if (widget) "No paired devices" else stringResource(R.string.connect_empty),
                text = if (widget) "Pair a device in Connect first." else stringResource(R.string.connect_hint))
        } else {
            if (queueUrls && devices.any { !it.isReachable }) {
                Text(stringResource(R.string.unreachable_device_url_share_text).trim())
            }
            SectionLabel(if (widget) "Choose a device for this widget" else "Choose a destination")
            SettingsGroup(sidePadding = 0.dp) {
                for (device in devices.sortedBy { it.name.lowercase() }) row {
                    val online by device.isReachableFlow.collectAsStateWithLifecycle()
                    SettingsRow(device.name, icon = device.deviceType.glyph(), subtitle = when {
                        online -> stringResource(R.string.connect_online)
                        queueUrls -> "Send when connected"
                        else -> "Offline"
                    }, onClick = { select(device) })
                }
            }
        }
    }
    if (refresh != null) PlaitTonalButton(refresh, Modifier.padding(16.dp).fillMaxWidth(), enabled = !refreshing) {
        if (refreshing) PlaitSpinner(size = 20.dp) else PlaitIcon(PlaitIcon.Refresh, null)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.refresh))
    }
}

@Composable
internal fun KeyboardStrip(connected: Boolean, press: (Int) -> Unit) {
    ToolTheme {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaitActionTile(PlaitIcon.KeyboardArrowDown, "Hide keyboard", { press(0) })
            PlaitTonalButton({ press(3) }, Modifier.weight(1f)) {
                PlaitIcon(if (connected) PlaitIcon.Devices else PlaitIcon.CloudOff, null)
                Spacer(Modifier.width(8.dp))
                Text(if (connected) stringResource(R.string.connect_online) else "Offline")
            }
            PlaitActionTile(PlaitIcon.Settings, stringResource(R.string.settings), { press(1) })
            PlaitActionTile(PlaitIcon.Keyboard, "Switch keyboard", { press(2) })
        }
    }
}
