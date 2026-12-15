/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.plait.design.*
import org.kde.kdeconnect.Device
import org.kde.kdeconnect_tp.R

internal fun AppCompatActivity.tool(
    title: Int,
    device: Device? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    enableEdgeToEdge()
    setContent {
        ToolTheme {
            val online = device?.isReachableFlow?.collectAsStateWithLifecycle()?.value ?: true
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .navigationBarsPadding().imePadding()) {
                PlaitAppBar(stringResource(title), onBack = { onBackPressedDispatcher.onBackPressed() }) {
                    if (online) actions()
                }
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize(), content = content)
                    if (!online && device != null) Disconnected(device.name)
                }
            }
        }
    }
}

@Composable
internal fun ToolSettings(open: () -> Unit) {
    PlaitIconButton(PlaitIcon.Settings, stringResource(R.string.settings), open)
}

@Composable
internal fun ToolMenu(items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PlaitIconButton(PlaitIcon.MoreVert, stringResource(R.string.connect_more), { open = true })
        PlaitMenu(open, { open = false }) { items { open = false } }
    }
}

@Composable
internal fun ColumnScope.BottomTools(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
        horizontalAlignment = Alignment.CenterHorizontally, content = content)
}

@Composable
internal fun ToolRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
internal fun ColumnScope.Ringing(found: () -> Unit) {
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        TonalTile(PlaitIcon.NotificationsActive, size = 104.dp)
        Text(stringResource(R.string.tool_ringing), style = MaterialTheme.typography.headlineSmall)
    }
    PlaitFilledButton(found, Modifier.fillMaxWidth().padding(20.dp).heightIn(min = 72.dp)) {
        Text(stringResource(R.string.findmyphone_found), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun ToolTheme(content: @Composable () -> Unit) {
    PlaitTheme {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}
