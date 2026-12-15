/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.plait.design.*
import org.kde.kdeconnect.DeviceType
import org.kde.kdeconnect.PairingHandler.PairState
import org.kde.kdeconnect.ui.compose.screen.pairing.PairingUiState
import org.kde.kdeconnect_tp.R

internal fun DeviceType?.glyph() = when (this) {
    DeviceType.PHONE -> PlaitIcon.PhoneAndroid
    DeviceType.TABLET -> PlaitIcon.Tablet
    DeviceType.LAPTOP -> PlaitIcon.Laptop
    DeviceType.DESKTOP -> PlaitIcon.Desktop
    DeviceType.TV -> PlaitIcon.Tv
    null -> PlaitIcon.Devices
}

@Composable
internal fun DiscoveryScreen(
    uiState: PairingUiState,
    phoneName: String,
    bridge: ConnectBridge,
    settings: () -> Unit,
    about: () -> Unit,
    trusted: () -> Unit,
    onWifiSettingsClick: () -> Unit,
    onNotificationSettingsClick: () -> Unit,
    onLocalNetworkPermissionClick: () -> Unit,
    onRefresh: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(colors.surface).safeDrawingPadding()) {
        PlaitTopBar(stringResource(R.string.kde_connect),
            subtitle = stringResource(R.string.connect_this_device, phoneName)) {
            PlaitIconButton(PlaitIcon.Info, stringResource(R.string.about), about)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            if (!uiState.hasLocalNetworkPermission)
                Hint(PlaitIcon.Lan, R.string.connect_network, onLocalNetworkPermissionClick)
            if (!uiState.hasNotificationsPermission)
                Hint(PlaitIcon.Notifications, R.string.connect_notification, onNotificationSettingsClick)
            if (!uiState.isWifiAvailable && uiState.available.isEmpty() && uiState.connected.isEmpty())
                Hint(PlaitIcon.Wifi, R.string.no_wifi, onWifiSettingsClick)
            else if (!uiState.isTrustedNetwork)
                Hint(PlaitIcon.Shield, R.string.on_non_trusted_message, trusted)
            if (uiState.hasDuplicateNames) Hint(PlaitIcon.Warning, R.string.pairing_duplicate_names)
            val groups = listOf(
                R.string.category_connected_devices to uiState.connected,
                R.string.connect_nearby to uiState.available,
                R.string.category_remembered_devices to uiState.remembered
            )
            if (groups.all { it.second.isEmpty() }) {
                Spacer(Modifier.height(72.dp))
                PlaitEmptyState(PlaitIcon.Radar, stringResource(R.string.connect_empty),
                    text = stringResource(R.string.connect_hint))
            }
            for ((label, peers) in groups) {
                if (peers.isEmpty()) continue
                SectionLabel(stringResource(label))
                SettingsGroup {
                    for (peer in peers.sortedBy { it.name.lowercase() }) row {
                        val status = when {
                            peer.id in bridge.invitations -> R.string.connect_invitation
                            peer.summaryRes != 0 -> peer.summaryRes
                            !peer.isReachable -> R.string.connect_offline_label
                            peer.isPaired -> R.string.connect_online
                            else -> R.string.request_pairing
                        }
                        ListRow(peer.name, subtitle = stringResource(status),
                            lead = { TonalTile(bridge.types[peer.id].glyph(), active = peer.isReachable) },
                            trailing = { PlaitIcon(PlaitIcon.ChevronRight, null, tint = colors.onSurfaceVariant) },
                            onClick = { bridge.select(peer.id) })
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        PlaitBottomStrip {
            PlaitTonalButton(settings, Modifier.weight(1f)) {
                PlaitIcon(PlaitIcon.Settings, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings))
            }
            PlaitFilledButton(onRefresh, Modifier.weight(1f), enabled = !uiState.isRefreshing) {
                if (uiState.isRefreshing) PlaitSpinner(size = 20.dp) else PlaitIcon(PlaitIcon.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (uiState.isRefreshing) R.string.connect_searching else R.string.refresh))
            }
        }
    }
    bridge.pairing?.let { peer ->
        PairingSheet(peer, uiState.isRefreshing, onRefresh, bridge::dismiss, { bridge.forget(peer) }) { bridge.act(peer, it) }
    }
}

@Composable
private fun Hint(icon: Int, message: Int, action: (() -> Unit)? = null) {
    PlaitCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), onClick = action) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TonalTile(icon)
            Text(stringResource(message), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (action != null) PlaitIcon(PlaitIcon.ChevronRight, null)
        }
    }
}

@Composable
private fun PairingSheet(
    peer: Pairing,
    refreshing: Boolean,
    refresh: () -> Unit,
    dismiss: () -> Unit,
    forget: () -> Unit,
    act: (cancel: Boolean) -> Unit
) {
    val incoming = peer.state == PairState.RequestedByPeer
    val waiting = peer.state == PairState.Requested
    val title = when {
        peer.name == null -> stringResource(R.string.connect_unknown)
        !peer.reachable -> stringResource(R.string.connect_offline, peer.name)
        incoming -> stringResource(R.string.connect_incoming, peer.name)
        waiting -> stringResource(R.string.connect_pending, peer.name)
        else -> stringResource(R.string.connect_pair, peer.name)
    }
    PlaitScrollSheet(onDismiss = dismiss, title = title) {
        val colors = MaterialTheme.colorScheme
        val body = when {
            !peer.reachable -> if (peer.state == PairState.Paired) R.string.unreachable_description
                else R.string.unreachable_unpaired_description
            incoming || waiting -> R.string.connect_code
            else -> R.string.connect_consent
        }
        Text(stringResource(body), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        if (peer.reachable && (waiting || incoming)) {
            PlaitCard(Modifier.fillMaxWidth(), color = colors.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.connect_code_label), style = MaterialTheme.typography.labelLarge,
                        color = colors.onPrimaryContainer)
                    Text(peer.code.orEmpty(), style = MaterialTheme.typography.headlineLarge,
                        color = colors.onPrimaryContainer)
                }
            }
            if (waiting) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlaitSpinner(size = 20.dp)
                Text(stringResource(R.string.connect_wait), style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface)
            }
        }
        if (peer.error != null && peer.reachable) {
            val message = if (peer.error == stringResource(R.string.error_timed_out))
                stringResource(R.string.connect_timeout) else peer.error
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
        }
        if (!peer.reachable && peer.state == PairState.Paired) {
            PlaitTextButton(stringResource(R.string.device_menu_unpair), forget, destructive = true)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                !peer.reachable -> {
                    PlaitTonalButton(dismiss, Modifier.weight(1f)) { Text(stringResource(R.string.close)) }
                    PlaitFilledButton(refresh, Modifier.weight(1f), enabled = !refreshing) {
                        Text(stringResource(if (refreshing) R.string.connect_searching else R.string.refresh))
                    }
                }
                waiting -> PlaitTonalButton({ act(true) }, Modifier.weight(1f)) {
                    Text(stringResource(R.string.cancel_pairing))
                }
                else -> {
                    PlaitTonalButton({ if (incoming) act(true) else dismiss() }, Modifier.weight(1f)) {
                        Text(stringResource(if (incoming) R.string.pairing_reject else R.string.cancel))
                    }
                    PlaitFilledButton({ act(false) }, Modifier.weight(1.3f), enabled = !incoming || !peer.code.isNullOrEmpty()) {
                        Text(stringResource(when {
                            incoming -> R.string.pairing_accept
                            peer.error != null -> R.string.connect_retry
                            else -> R.string.request_pairing
                        }))
                    }
                }
            }
        }
    }
}
