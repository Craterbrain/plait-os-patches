/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2023 Dmitry Yudin <dgyudin@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.mousepad

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import app.plait.connect.ui.*
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect_tp.R

private const val INPUT_CACHE_KEY = "compose_send_input_cache"

class ComposeSendActivity : AppCompatActivity() {
    private lateinit var plugin: MousePadPlugin
    private val userInput = mutableStateOf(String())
    private val prefs by lazy { PreferenceManager.getDefaultSharedPreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs.getString(INPUT_CACHE_KEY, null)?.let { userInput.value = it }

        plugin = KdeConnect.getInstance().getDevicePlugin<MousePadPlugin>(intent.getStringExtra(EXTRA_DEVICE_ID))
            ?: return finish()

        tool(R.string.compose_send_title, plugin.device) {
            EditMessage(userInput.value, { userInput.value = it }, ::clearComposeInput, ::sendComposed)
        }
    }

    override fun onStop() {
        super.onStop()
        prefs.edit {
            if (userInput.value.isNotBlank()) putString(INPUT_CACHE_KEY,userInput.value)
            else remove(INPUT_CACHE_KEY)
        }
    }

    private fun sendComposed() {
        if (!plugin.device.isReachable) {
            // Keep the text so it can be sent once the device reconnects
            Toast.makeText(this, R.string.error_not_reachable, Toast.LENGTH_SHORT).show()
            return
        }
        plugin.sendText(userInput.value)
        clearComposeInput()
    }

    private fun clearComposeInput() {
        userInput.value = String()
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
    }
}
