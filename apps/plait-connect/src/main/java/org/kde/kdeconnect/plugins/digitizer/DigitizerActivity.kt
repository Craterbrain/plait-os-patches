/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2025 Martin Sh <hemisputnik@proton.me>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.digitizer

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.plait.connect.ui.*
import kotlin.math.roundToInt
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.base.BaseActivity
import org.kde.kdeconnect.extensions.viewBinding
import org.kde.kdeconnect.ui.PluginSettingsActivity
import org.kde.kdeconnect.ui.compose.components.DeviceDisconnectedOverlay
import org.kde.kdeconnect_tp.R
import org.kde.kdeconnect_tp.databinding.ActivityDigitizerBinding

class DigitizerActivity : BaseActivity<ActivityDigitizerBinding>(), DrawingPadView.EventListener {
    override val binding: ActivityDigitizerBinding by viewBinding(ActivityDigitizerBinding::inflate)

    private lateinit var fullscreenBackCallback: OnBackPressedCallback

    private var touching by mutableStateOf(false)
    private lateinit var plugin: DigitizerPlugin

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        plugin = KdeConnect.getInstance().getDevicePlugin<DigitizerPlugin>(intent.getStringExtra(EXTRA_DEVICE_ID))
            ?: return finish()
        binding.drawingPad.eventListener = this
        binding.toolBar.setContent {
            ToolTheme {
                DrawingBar(binding.drawingPad, { onBackPressedDispatcher.onBackPressed() }, ::enableFullscreen) {
                    startActivity(PluginSettingsActivity.createIntent(this, plugin.device.deviceId, plugin.pluginKey))
                }
            }
        }
        binding.buttonDraw.setContent {
            ToolTheme {
                DrawModifier(touching) { binding.drawingPad.fingerTouchEventsEnabled = it }
            }
        }
        binding.disconnected.setContent { DeviceDisconnectedOverlay(plugin.device) }
        fullscreenBackCallback = onBackPressedDispatcher.addCallback(this, enabled = false) {
            disableFullscreen()
        }
    }

    private fun enableFullscreen() {
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        binding.toolBar.visibility = View.GONE
        windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())

        fullscreenBackCallback.isEnabled = true
    }

    private fun disableFullscreen() {
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT

        binding.toolBar.visibility = View.VISIBLE
        windowInsetsController.show(WindowInsetsCompat.Type.systemBars())

        fullscreenBackCallback.isEnabled = false
    }

    override fun onStart() {
        super.onStart()
        // During onStart, the views aren't laid out yet.
        // We must wait a frame for the view to get laid out before we can query its size.
        binding.drawingPad.post {
            plugin.startSession(
                binding.drawingPad.width,
                binding.drawingPad.height,
                (resources.displayMetrics.xdpi * INCHES_TO_MM).roundToInt(),
                (resources.displayMetrics.ydpi * INCHES_TO_MM).roundToInt()
            )
        }

        val prefHideDrawButton = plugin.preferences.getBoolean(getString(R.string.digitizer_preference_key_hide_draw_button), false)
        binding.buttonDraw.visibility = if (prefHideDrawButton) View.GONE else View.VISIBLE

        binding.buttonDraw.layoutParams = (binding.buttonDraw.layoutParams as FrameLayout.LayoutParams).also {
            @SuppressLint("RtlHardcoded")
            when (plugin.preferences.getString(getString(R.string.digitizer_preference_key_draw_button_side), "bottom_left")) {
                "top_left" -> it.gravity = Gravity.TOP or Gravity.LEFT
                "top_right" -> it.gravity = Gravity.TOP or Gravity.RIGHT
                "bottom_left" -> it.gravity = Gravity.BOTTOM or Gravity.LEFT
                "bottom_right" -> it.gravity = Gravity.BOTTOM or Gravity.RIGHT
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (::plugin.isInitialized) {
            plugin.endSession()
        }
    }

    override fun onToolEvent(event: ToolEvent) {
        plugin.reportEvent(event)
    }

    override fun onFingerTouchEvent(touching: Boolean) {
        this.touching = touching
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
        private const val INCHES_TO_MM = 0.0393701
    }
}
