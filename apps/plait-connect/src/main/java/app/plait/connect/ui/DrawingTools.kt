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
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.plait.design.*
import org.kde.kdeconnect.plugins.digitizer.DrawingPadView
import org.kde.kdeconnect_tp.R

@Composable
internal fun DrawingBar(pad: DrawingPadView, back: () -> Unit, fullscreen: () -> Unit, settings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    SideEffect {
        pad.backgroundPaint.color = colors.surface.toArgb()
        pad.linePaint.color = colors.outlineVariant.toArgb()
        pad.invalidate()
    }
    Box(Modifier.background(colors.surface)) {
        PlaitAppBar(stringResource(R.string.pref_plugin_digitizer), onBack = back) {
            PlaitActionTile(PlaitIcon.AspectRatio, stringResource(R.string.presenter_fullscreen), fullscreen)
            ToolSettings(settings)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DrawModifier(enabled: Boolean, hold: (Boolean) -> Unit) {
    var held by remember { mutableStateOf(false) }
    PlaitActionTile(PlaitIcon.TouchApp, stringResource(R.string.digitizer_draw_button), {},
        Modifier.pointerInteropFilter { event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (enabled) { held = true; hold(true) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { held = false; hold(false) }
            }
            true
        }, main = held && enabled, enabled = enabled, size = 72.dp)
}
