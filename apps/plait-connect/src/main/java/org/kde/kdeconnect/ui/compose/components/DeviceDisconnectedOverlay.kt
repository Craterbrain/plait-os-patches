/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2026 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.compose.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.kde.kdeconnect.Device
import app.plait.design.PlaitTheme
import app.plait.connect.ui.Disconnected

/**
 * Covers the content it's placed over with a "device not reachable" message while the device is
 * disconnected, blocking any interaction with what's below. Shows nothing while it's reachable.
 */
@Composable
fun DeviceDisconnectedOverlay(device: Device, modifier: Modifier = Modifier) {
    val isReachable by device.isReachableFlow.collectAsStateWithLifecycle()
    if (isReachable) return

    PlaitTheme { Disconnected(device.name, modifier) }
}
