/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.MotionEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.plait.design.*
import kotlinx.coroutines.delay
import org.kde.kdeconnect.plugins.presenter.PresenterPlugin
import org.kde.kdeconnect_tp.R

@Composable
internal fun ColumnScope.Presentation(
    plugin: PresenterPlugin, listener: SensorEventListener, hint: Int?,
    timer: Boolean, zoom: Boolean, closeTimer: () -> Unit, closeZoom: () -> Unit
) {
    val online by plugin.device.isReachableFlow.collectAsStateWithLifecycle()
    BottomTools {
        TonalTile(PlaitIcon.Slideshow, size = 72.dp)
        Text(plugin.device.name, style = MaterialTheme.typography.headlineSmall)
        if (hint != null) PlaitTextCard { Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium) }
        if (timer) PresentationTimer(closeTimer)
        if (zoom) PlaitCard(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.presenter_zoom), Modifier.weight(1f))
                PlaitActionTile(PlaitIcon.Remove, stringResource(R.string.presenter_zoom_out), plugin::sendZoomOut)
                PlaitActionTile(PlaitIcon.Add, stringResource(R.string.presenter_zoom_in), plugin::sendZoomIn)
                PlaitIconButton(PlaitIcon.Close, stringResource(R.string.close), closeZoom)
            }
        }
        Spacer(Modifier.height(18.dp))
        ToolRow {
            Slide(PlaitIcon.Back, R.string.mpris_previous, plugin::sendPrevious)
            Slide(PlaitIcon.Forward, R.string.mpris_next, plugin::sendNext)
        }
        if (online) Pointer(plugin, listener)
    }
}

@Composable
private fun RowScope.Slide(icon: Int, label: Int, click: () -> Unit) {
    PlaitCard(Modifier.weight(1f), onClick = click) {
        Column(Modifier.fillMaxWidth().padding(vertical = 38.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            TonalTile(icon, size = 56.dp)
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Pointer(plugin: PresenterPlugin, listener: SensorEventListener) {
    val sensors = LocalContext.current.getSystemService<SensorManager>() ?: return
    val gyro = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return
    val haptics = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    fun release() {
        if (!held) return
        held = false
        sensors.unregisterListener(listener)
        plugin.stopPointer()
    }
    DisposableEffect(listener) { onDispose { release() } }
    PlaitCard(Modifier.fillMaxWidth().pointerInteropFilter { event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                held = true
                sensors.registerListener(listener, gyro, SensorManager.SENSOR_DELAY_GAME)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                release()
            }
        }
        true
    }, color = if (held) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.presenter_pointer), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun PresentationTimer(close: () -> Unit) {
    var elapsed by rememberSaveable { mutableLongStateOf(0L) }
    var running by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(running) {
        val start = SystemClock.elapsedRealtime() - elapsed
        while (running) {
            elapsed = SystemClock.elapsedRealtime() - start
            delay(200)
        }
    }
    PlaitCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(DateUtils.formatElapsedTime(elapsed / 1000), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            PlaitActionTile(if (running) PlaitIcon.Pause else PlaitIcon.Play,
                stringResource(if (running) R.string.mpris_pause else R.string.mpris_play), { running = !running })
            PlaitIconButton(PlaitIcon.Refresh, stringResource(R.string.presenter_reset_timer), { running = false; elapsed = 0 })
            PlaitIconButton(PlaitIcon.Close, stringResource(R.string.close), close)
        }
    }
}
