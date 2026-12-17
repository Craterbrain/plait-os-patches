/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalContext
import org.kde.kdeconnect.BackgroundService
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import app.plait.design.*
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.DeviceType
import org.kde.kdeconnect.helpers.security.SslHelper
import org.kde.kdeconnect.plugins.battery.BatteryPlugin
import org.kde.kdeconnect.plugins.battery.DeviceBatteryInfo
import org.kde.kdeconnect.plugins.connectivityreport.ConnectivityReportPlugin
import org.kde.kdeconnect_tp.R

internal data class DeviceOverview(
    val name: String,
    val type: DeviceType,
    val battery: DeviceBatteryInfo?,
    val networks: List<String>,
    val actions: List<DeviceAction>,
    val access: List<AccessRequest>,
    val protocol: Int,
    val fingerprint: String
) {
    companion object {
        fun read(device: Device) = DeviceOverview(
            device.name, device.deviceType, device.getPlugin<BatteryPlugin>()?.remoteBatteryInfo,
            device.getPlugin<ConnectivityReportPlugin>()?.remoteConnectivityInfo?.values.orEmpty()
                .map {
                    when (it.signalStrength) {
                        in 0..4 -> "${it.networkType} · ${it.signalStrength}/4"
                        in 5..97 -> "${it.networkType} · ${it.signalStrength} ASU"
                        else -> it.networkType
                    }
                },
            DeviceAction.available(device), AccessRequest.forDevice(device), device.protocolVersion,
            SslHelper.getCertificateHash(device.certificate)
        )
    }
}

private enum class Sheet { Access, Encryption, Unpair }

@Composable
internal fun DeviceScreen(
    peer: DeviceOverview,
    back: () -> Unit,
    settings: () -> Unit,
    execute: (DeviceAction) -> Unit,
    request: (AccessRequest) -> Unit,
    unpair: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    val close = { sheet = null }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
        PlaitAppBar(peer.name, onBack = back) {
            Box {
                PlaitActionTile(PlaitIcon.MoreVert, stringResource(R.string.connect_more), { menu = true })
                PlaitMenu(menu, { menu = false }) {
                    PlaitMenuItem(stringResource(R.string.connect_security), {
                        menu = false
                        sheet = Sheet.Encryption
                    }, PlaitIcon.Fingerprint)
                    PlaitMenuItem(stringResource(R.string.device_menu_unpair), {
                        menu = false
                        sheet = Sheet.Unpair
                    }, PlaitIcon.PersonRemove, destructive = true)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
            val columns = when {
                maxWidth >= 640.dp -> 3
                maxWidth < 360.dp -> 1
                else -> 2
            }
            // Short content rests against the bottom. Narrow and enlarged layouts scroll as a unit.
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)) {
                Spacer(Modifier.height(12.dp))
                ConnectionStatus(peer)
                if (peer.access.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    SettingsGroup {
                        row {
                            SettingsRow(stringResource(R.string.connect_access),
                                subtitle = pluralStringResource(R.plurals.connect_missing, peer.access.size, peer.access.size),
                                icon = PlaitIcon.Shield, onClick = { sheet = Sheet.Access })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (peer.actions.isEmpty()) {
                    PlaitEmptyState(PlaitIcon.Apps, stringResource(R.string.connect_no_actions),
                        text = stringResource(R.string.connect_no_actions_hint))
                } else {
                    SectionLabel(stringResource(R.string.connect_actions))
                    for (group in peer.actions.chunked(columns)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (action in group) {
                                PlaitCard(Modifier.weight(1f).fillMaxHeight(), onClick = { execute(action) }) {
                                    Row(Modifier.fillMaxSize().heightIn(min = 76.dp).padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        TonalTile(action.glyph)
                                        Text(stringResource(action.label), style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                PlaitTonalButton(settings, Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    PlaitIcon(PlaitIcon.Tune, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.device_menu_plugins))
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    when (sheet) {
        Sheet.Access -> PlaitScrollSheet(close, stringResource(R.string.connect_access)) {
            for ((optional, requests) in peer.access.groupBy { it.optional }) {
                Text(stringResource(if (optional) R.string.connect_optional else R.string.connect_required),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SettingsGroup(sidePadding = 0.dp, inset = 14.dp) {
                    for (access in requests) row {
                        SettingsRow(access.name, onClick = { close(); request(access) })
                    }
                }
            }
        }
        Sheet.Encryption -> PlaitScrollSheet(close, stringResource(R.string.connect_security)) {
            Text(stringResource(R.string.connect_protocol, peer.protocol))
            Text(stringResource(R.string.connect_fingerprints), style = MaterialTheme.typography.titleMedium)
            Fingerprint(stringResource(R.string.connect_local_cert), remember { SslHelper.getCertificateHash(SslHelper.certificate) })
            Fingerprint(peer.name, peer.fingerprint)
            PlaitTonalButton(close, Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        }
        Sheet.Unpair -> UnpairDialog(peer.name, close) { close(); unpair() }
        null -> Unit
    }
}

@Composable
internal fun UnpairDialog(name: String, dismiss: () -> Unit, confirm: () -> Unit) {
    PlaitDialog(
        title = stringResource(R.string.connect_forget_title, name),
        confirm = stringResource(R.string.device_menu_unpair),
        onConfirm = confirm,
        onDismiss = dismiss,
        dismiss = stringResource(R.string.cancel),
        destructive = true
    ) {
        Text(stringResource(R.string.connect_forget_body))
    }
}

@Composable
private fun ConnectionStatus(peer: DeviceOverview) {
    PlaitCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TonalTile(peer.type.glyph(), size = 52.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StateChip(stringResource(R.string.connect_online), Tone.Success)
                peer.battery?.let {
                    val label = when {
                        it.isCharging -> R.string.battery_status_charging_format
                        BatteryPlugin.isLowBattery(it) -> R.string.battery_status_low_format
                        else -> R.string.battery_status_format
                    }
                    Text(stringResource(label, it.currentCharge), style = MaterialTheme.typography.bodyMedium)
                }
                if (peer.networks.isNotEmpty()) {
                    Text(peer.networks.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun Fingerprint(label: String, hash: String) {
    PlaitCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            SelectionContainer {
                Text(hash.trimEnd(':').chunked(24).joinToString("\n") { it.trimEnd(':') },
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
            }
        }
    }
}

@Composable
internal fun Disconnected(name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .navigationBarsPadding().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center
    ) {
        PlaitEmptyState(PlaitIcon.CloudOff, stringResource(R.string.connect_lost),
            text = stringResource(R.string.connect_lost_body, name),
            action = stringResource(R.string.refresh),
            onAction = { BackgroundService.ForceRefreshConnections(context) })
    }
}

@Composable
internal fun AccessSheet(title: String?, reason: String, positive: String, negative: String?,
                         accept: () -> Unit, cancel: () -> Unit) {
    PlaitSheetSurface(title) {
        Text(reason, style = MaterialTheme.typography.bodyLarge)
        PlaitFilledButton(accept, Modifier.fillMaxWidth()) { Text(positive) }
        if (negative != null) PlaitTonalButton(cancel, Modifier.fillMaxWidth()) { Text(negative) }
    }
}
