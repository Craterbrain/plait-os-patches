/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2021 Daniel Weigl <DanielWeigl@gmx.at>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.mousepad

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.*
import androidx.preference.PreferenceManager
import app.plait.connect.ui.*
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.SafeTextChecker
import org.kde.kdeconnect_tp.R

class SendKeystrokesToHostActivity : AppCompatActivity() {

    private var contentIsOkay: Boolean = false

    private var draft by mutableStateOf("")
    private var peers by mutableStateOf<List<Device>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tool(R.string.sendkeystrokes_textbox_hint) {
            SendKeys(draft, { draft = it; contentIsOkay = false }, peers, ::deviceClicked)
        }
    }

    override fun onStart() {
        super.onStart()

        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        if (!prefs.getBoolean(getString(R.string.pref_sendkeystrokes_enabled), true)) {
            Toast.makeText(applicationContext, R.string.sendkeystrokes_disabled_toast, Toast.LENGTH_LONG).show()
            finish()
        } else {
            val intent = intent
            val type = intent.type

            if ("text/x-keystrokes" == type) {
                val toSend = intent.getStringExtra(Intent.EXTRA_TEXT)
                draft = toSend.orEmpty()

                // if the preference send_safe_text_immediately is true, we will check if exactly one
                // device is connected and send the text to it without user confirmation, to make sending of
                // short and safe text like PINs/TANs very fluent
                //
                // (contentIsOkay gets used in updateDeviceList again)
                if (prefs.getBoolean(getString(R.string.pref_send_safe_text_immediately), true)) {
                    val safeTextChecker = SafeTextChecker(SAFE_CHARS, MAX_SAFE_LENGTH)
                    contentIsOkay = safeTextChecker.isSafe(toSend)
                } else {
                    contentIsOkay = false
                }

                // If we trust the sending app, check if there is only one device paired / reachable...
                if (contentIsOkay) {
                    val reachableDevices = KdeConnect.getInstance().devices.values
                        .filter { it.isReachable }
                        .take(2) // we only need the first two; if its more than one, we need to show the user the device-selection

                    // if its exactly one just send the text to it
                    if (reachableDevices.size == 1) {
                        // send the text and close this activity
                        sendKeys(reachableDevices[0])
                        finish()
                        return
                    }
                }

                KdeConnect.getInstance().addDeviceListChangedCallback("SendKeystrokesToHostActivity") {
                    runOnUiThread { updateDeviceList() }
                }
                BackgroundService.ForceRefreshConnections(this) // force a network re-discover
                updateDeviceList()
            } else {
                Toast.makeText(applicationContext, R.string.sendkeystrokes_wrong_data, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onStop() {
        KdeConnect.getInstance().removeDeviceListChangedCallback("SendKeystrokesToHostActivity")
        super.onStop()
    }

    private fun sendKeys(deviceId: Device) {
        val toSend = draft.trim()
        if (toSend.isNotEmpty()) {
            val plugin = KdeConnect.getInstance().getDevicePlugin(deviceId.deviceId, MousePadPlugin::class.java)
            if (plugin == null) {
                finish()
                return
            }
            plugin.sendText(toSend)
            Toast.makeText(
                applicationContext,
                getString(R.string.tool_sent, deviceId.name),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun updateDeviceList() {
        if (isFinishing) return
        val devicesList = KdeConnect.getInstance().devices.values.filter { it.isReachable && it.isPaired }
        peers = devicesList

        // only one device is connected and we trust the text to send -> send it and close the activity.
        // Usually we already check it in `onStart` - but if the BackgroundService was not started/connected to the host
        // it will not have the deviceList in memory. Use this callback as second chance (but it will flicker a bit, because the activity might
        // already been visible and get closed again quickly)
        if (devicesList.size == 1 && contentIsOkay) {
            val device = devicesList[0]
            sendKeys(device)
            finish() // close the activity
        }
    }

    private fun deviceClicked(device: Device) {
        sendKeys(device)
        finish() // close the activity
    }

    companion object {
        // text with these length and content can be send without user confirmation.
        // more or less chosen arbitrarily, so that we allow short PINS and TANS without interruption (if only one device is connected)
        // but also be on the safe side, so that apps cant send any harmful content
        const val MAX_SAFE_LENGTH = 8
        const val SAFE_CHARS = "1234567890"
    }
}
