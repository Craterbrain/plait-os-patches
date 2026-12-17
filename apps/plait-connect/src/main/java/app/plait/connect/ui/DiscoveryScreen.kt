/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
    Scaffold(
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        containerColor = colors.surface,
        topBar = {
            PlaitTopBar(stringResource(R.string.kde_connect),
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).testTag("discovery_header"),
                subtitle = stringResource(R.string.connect_this_device, phoneName),
                showAppVersion = true) {
                PlaitActionTile(PlaitIcon.Info, stringResource(R.string.about), about)
                PlaitActionTile(PlaitIcon.Settings, stringResource(R.string.settings), settings)
            }
        },
        bottomBar = {
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainerLow)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .height(80.dp).testTag("discovery_bar").padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (uiState.isRefreshing) {
                    val searching = stringResource(R.string.connect_searching)
                    Box(Modifier.size(48.dp).semantics {
                        contentDescription = searching
                        liveRegion = LiveRegionMode.Polite
                    }, contentAlignment = Alignment.Center) { PlaitSpinner(size = 24.dp) }
                } else {
                    PlaitActionTile(PlaitIcon.Refresh, stringResource(R.string.refresh), onRefresh,
                        Modifier.testTag("refresh"), main = true)
                }
            }
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!uiState.hasLocalNetworkPermission)
                item { Hint(PlaitIcon.Lan, R.string.connect_network, onLocalNetworkPermissionClick) }
            if (!uiState.hasNotificationsPermission)
                item { Hint(PlaitIcon.Notifications, R.string.connect_notification, onNotificationSettingsClick) }
            if (!uiState.isWifiAvailable && uiState.available.isEmpty() && uiState.connected.isEmpty())
                item { Hint(PlaitIcon.Wifi, R.string.no_wifi, onWifiSettingsClick) }
            else if (!uiState.isTrustedNetwork)
                item { Hint(PlaitIcon.Shield, R.string.on_non_trusted_message, trusted) }
            if (uiState.hasDuplicateNames) item { Hint(PlaitIcon.Warning, R.string.pairing_duplicate_names) }
            val groups = listOf(
                R.string.category_connected_devices to uiState.connected,
                R.string.connect_nearby to uiState.available,
                R.string.category_remembered_devices to uiState.remembered
            )
            if (groups.all { it.second.isEmpty() }) {
                item {
                    PlaitEmptyState(PlaitIcon.Radar, stringResource(R.string.connect_empty),
                        text = stringResource(R.string.connect_hint))
                }
            }
            for ((label, peers) in groups) {
                if (peers.isEmpty()) continue
                item(key = label) {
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
            }
        }
    }
    bridge.pairing?.let { peer ->
        PairingSheet(peer, uiState.isRefreshing, onRefresh, bridge::dismiss, { bridge.forget(peer) }) { bridge.act(peer, it) }
    }
}

@Composable
private fun Hint(icon: Int, message: Int, action: (() -> Unit)? = null) {
    val tone = if (icon == PlaitIcon.Warning || icon == PlaitIcon.Shield) Tone.Warning else Tone.Accent
    NoticeCard(tone, Modifier.padding(horizontal = 12.dp)) {
        val target = if (action == null) Modifier else Modifier.clickable(onClick = action)
        Row(target.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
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
            NoticeCard(Tone.Danger, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (!peer.reachable && peer.state == PairState.Paired && peer.name != null) {
            val confirming = rememberSaveable(peer.id) { mutableStateOf(false) }
            PlaitTextButton(stringResource(R.string.device_menu_unpair), { confirming.value = true }, destructive = true)
            if (confirming.value) UnpairDialog(peer.name, { confirming.value = false }, forget)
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
