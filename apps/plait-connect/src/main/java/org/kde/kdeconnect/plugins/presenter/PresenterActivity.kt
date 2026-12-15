/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2023 Dmitry Yudin <dgyudin@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.presenter

import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.os.Build
import android.os.Bundle
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.view.KeyEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.media.VolumeProviderCompat
import app.plait.connect.ui.*
import app.plait.design.PlaitIcon
import app.plait.design.PlaitMenuItem
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect_tp.R

private const val VOLUME_UP = 1
private const val VOLUME_DOWN = -1

class PresenterActivity : AppCompatActivity(), SensorEventListener, OnSharedPreferenceChangeListener {

    private val offScreenControlsSupported = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA
    private val mediaSession by lazy {
        if (offScreenControlsSupported) MediaSessionCompat(this, "kdeconnect") else null
    }
    private lateinit var plugin : PresenterPlugin
    private var prefsApplied = false
    private var volumeKeys = false
    private lateinit var prefs: SharedPreferences
    private var sensitivity = 0.03f
    private var zoomControlsVisible by mutableStateOf(false)
    private var timerVisible by mutableStateOf(false)

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_GYROSCOPE) {
            val xPos = -event.values[2] * sensitivity
            val yPos = -event.values[0] * sensitivity

            plugin.sendPointer(xPos, yPos)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // ignored
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        plugin = KdeConnect.getInstance().getDevicePlugin<PresenterPlugin>(intent.getStringExtra(EXTRA_DEVICE_ID))
            ?: return finish()

        prefs = plugin.preferences
        prefs.registerOnSharedPreferenceChangeListener(this)
        applyPrefs()

        tool(R.string.connect_slides, plugin.device, actions = {
            ToolMenu { close ->
                PlaitMenuItem(stringResource(R.string.presenter_fullscreen), { close(); plugin.sendFullscreen() }, PlaitIcon.AspectRatio)
                PlaitMenuItem(stringResource(R.string.presenter_exit), { close(); plugin.sendEsc() }, PlaitIcon.Close)
                if (!timerVisible) PlaitMenuItem(stringResource(R.string.presenter_show_timer), { close(); timerVisible = true }, PlaitIcon.Timer)
                if (!zoomControlsVisible) PlaitMenuItem(stringResource(R.string.presenter_change_zoom), { close(); zoomControlsVisible = true }, PlaitIcon.Add)
            }
        }) {
            val hint = when {
                !volumeKeys -> null
                offScreenControlsSupported -> R.string.presenter_volume_keys_tip
                else -> R.string.presenter_volume_keys_foreground_tip
            }
            Presentation(plugin, this@PresenterActivity, hint, timerVisible, zoomControlsVisible,
                { timerVisible = false }, { zoomControlsVisible = false })
        }
        createMediaSession()
    }

    override fun onDestroy() {
        if (::prefs.isInitialized) {
            prefs.unregisterOnSharedPreferenceChangeListener(this)
        }
        mediaSession?.release()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Only override dispatchKeyEvent if offScreenControls is not supported
        if (offScreenControlsSupported){
            return super.dispatchKeyEvent(event)
        }

        val keyCode = event.keyCode
        val action = event.action
        if (volumeKeys) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && action == KeyEvent.ACTION_UP) {
                plugin.sendPrevious()
            } else if (keyCode == KeyEvent.KEYCODE_VOLUME_UP && action == KeyEvent.ACTION_UP) {
                plugin.sendNext()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun createMediaSession() {
        if (volumeKeys){
            mediaSession?.setPlaybackState(
                PlaybackStateCompat.Builder().setState(PlaybackStateCompat.STATE_PLAYING, 0, 0f).build()
            )
            mediaSession?.setPlaybackToRemote(volumeProvider)
            mediaSession?.setActive(true)
        }
    }

    private val volumeProvider = object : VolumeProviderCompat(VOLUME_CONTROL_RELATIVE, 0, 0) {
        override fun onAdjustVolume(direction: Int) {
            if (direction == VOLUME_UP) {
                plugin.sendNext()
            } else if (direction == VOLUME_DOWN) {
                plugin.sendPrevious()
            }
        }
    }

    override fun onSharedPreferenceChanged(
        sharedPreferences: SharedPreferences?,
        key: String?
    ) {
        if (prefsApplied) prefsApplied = false
    }

    private fun applyPrefs() {
        if (prefsApplied) return

        var scrollSensitivity = prefs.getInt(getString(R.string.pref_presenter_sensitivity), 50)
        scrollSensitivity += 10 // Do not allow near-zero sensitivity
        sensitivity = ((scrollSensitivity / 100f)/10f)*(6f/10f)

        volumeKeys = prefs.getBoolean(getString(R.string.pref_presenter_enable_volume_keys), true)

        prefsApplied = true
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
    }
}
