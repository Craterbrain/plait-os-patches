/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import android.view.MotionEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.plait.design.*
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.plugins.mousepad.KeyListenerView
import org.kde.kdeconnect.plugins.mousepad.MousePadPlugin
import org.kde.kdeconnect_tp.R

@Composable
internal fun ColumnScope.TouchPad(
    keys: KeyListenerView, peer: String, buttons: Boolean, drag: Boolean,
    touch: (MotionEvent) -> Boolean, left: () -> Unit, middle: () -> Unit, right: () -> Unit,
    keyboard: () -> Unit, compose: () -> Unit
) {
    var help by rememberSaveable { mutableStateOf(false) }
    PlaitCard(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TonalTile(PlaitIcon.TouchApp, size = 64.dp)
                Text(peer, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.tool_pad_hint), textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            AndroidView({ keys.apply { setOnTouchListener { _, event -> touch(event) } } }, Modifier.fillMaxSize())
        }
    }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (buttons) ToolRow {
            PlaitTonalButton(left, Modifier.weight(1f)) { Text(stringResource(R.string.tool_left)) }
            PlaitTonalButton(middle, Modifier.weight(1f)) { Text(stringResource(R.string.tool_middle)) }
            PlaitTonalButton(right, Modifier.weight(1f)) { Text(stringResource(R.string.tool_right)) }
        }
        ToolRow {
            if (!buttons) ToolMenu { close ->
                PlaitMenuItem(stringResource(R.string.middle_click), { close(); middle() })
                PlaitMenuItem(stringResource(R.string.right_click), { close(); right() })
            }
            PlaitActionTile(PlaitIcon.Help, stringResource(R.string.tool_gestures), { help = true })
            PlaitTonalButton(compose, Modifier.weight(1f)) { Text(stringResource(R.string.tool_compose)) }
            PlaitFilledButton(keyboard, Modifier.weight(1f)) { Text(stringResource(R.string.tool_keyboard)) }
        }
    }
    if (help) PlaitScrollSheet({ help = false }, stringResource(R.string.tool_gestures)) {
        Text(stringResource(if (drag) R.string.mousepad_info_double_tap else R.string.mousepad_info))
        PlaitTonalButton({ help = false }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
    }
}

@Composable
internal fun ColumnScope.EditMessage(value: String, edit: (String) -> Unit, clear: () -> Unit, send: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BottomTools {
        PlaitTextField(value, edit, stringResource(R.string.click_here_to_type),
            Modifier.focusRequester(focus).heightIn(min = 140.dp, max = 280.dp), singleLine = false)
        ToolRow {
            PlaitTonalButton(clear, Modifier.weight(1f), value.isNotEmpty()) { Text(stringResource(R.string.clear_compose)) }
            PlaitFilledButton(send, Modifier.weight(1f), value.isNotEmpty()) { Text(stringResource(R.string.send_compose)) }
        }
    }
}

@Composable
internal fun ColumnScope.SendKeys(value: String, edit: (String) -> Unit, peers: List<Device>, send: (Device) -> Unit) {
    BottomTools {
        PlaitTextField(value, edit, stringResource(R.string.click_here_to_type), singleLine = false)
        if (peers.isEmpty()) PlaitEmptyState(PlaitIcon.Devices, stringResource(R.string.tool_no_peer))
        else {
            SectionLabel(stringResource(R.string.sendkeystrokes_send_to))
            SettingsGroup(sidePadding = 0.dp) {
                peers.forEach { device ->
                    row { SettingsRow(device.name, icon = device.deviceType.glyph(), onClick = { send(device) }) }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.TvRemote(plugin: MousePadPlugin, mic: (() -> Unit)?, pad: () -> Unit) {
    val prefs = plugin.preferences
    BottomTools {
        TonalTile(PlaitIcon.Tv, size = 64.dp)
        Text(plugin.device.name, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(22.dp))
        PlaitActionTile(PlaitIcon.KeyboardArrowUp, stringResource(R.string.tool_up), plugin::sendUp, size = 76.dp)
        ToolRow {
            PlaitActionTile(PlaitIcon.Back, stringResource(R.string.tool_left), plugin::sendLeft, size = 76.dp)
            PlaitActionTile(PlaitIcon.Check, stringResource(R.string.ok), plugin::sendSelect, main = true, size = 88.dp)
            PlaitActionTile(PlaitIcon.Forward, stringResource(R.string.tool_right), plugin::sendRight, size = 76.dp)
        }
        PlaitActionTile(PlaitIcon.KeyboardArrowDown, stringResource(R.string.tool_down), plugin::sendDown, size = 76.dp)
        Spacer(Modifier.height(20.dp))
        ToolRow {
            if (prefs.getBoolean(stringResource(R.string.pref_bigscreen_show_back), true))
                PlaitActionTile(PlaitIcon.Undo, stringResource(R.string.tool_back), plugin::sendBack)
            if (prefs.getBoolean(stringResource(R.string.pref_bigscreen_show_home), true))
                PlaitActionTile(PlaitIcon.Home, stringResource(R.string.tool_home), plugin::sendHome)
            if (prefs.getBoolean(stringResource(R.string.pref_bigscreen_show_close), true))
                PlaitActionTile(PlaitIcon.Close, stringResource(R.string.close), plugin::sendClose)
            if (mic != null) PlaitActionTile(PlaitIcon.Mic, stringResource(R.string.tool_voice), mic)
        }
        PlaitTonalButton(pad, Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_mousepad)) }
    }
}
