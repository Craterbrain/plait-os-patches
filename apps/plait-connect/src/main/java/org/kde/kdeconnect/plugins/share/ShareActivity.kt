/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2026 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.share

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import app.plait.connect.ui.PeerPicker
import app.plait.connect.ui.tool
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.IntentHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect_tp.R

class ShareActivity : AppCompatActivity() {
    private var isRefreshing by mutableStateOf(value = false)
    private var uiDevices by mutableStateOf<List<Device>>(value = emptyList())
    private var intentHasUrl by mutableStateOf(value = false)
    private var shareStarted = false

    private fun refreshDevicesAction() {
        isRefreshing = true

        BackgroundService.ForceRefreshConnections(context = this)

        window.decorView.postDelayed({
            isRefreshing = false
        }, 1500)
    }

    private fun updateDeviceList() {
        val intent = intent
        val action = intent.action
        if (Intent.ACTION_SEND != action && Intent.ACTION_SEND_MULTIPLE != action) {
            finish()
            return
        }
        val devices = KdeConnect.getInstance().devices.values
        this.intentHasUrl = IntentHelper.parseIntentUrls(intent).isNotEmpty()
        val sharePluginKey = Plugin.getPluginKey(SharePlugin::class.java)
        this.uiDevices = devices
            .filter { device -> device.isPaired && (intentHasUrl || device.isReachable) && device.isPluginEnabled(sharePluginKey) }
            .toList()
    }

    private fun shareToDeviceAndFinish(
        deviceId: String,
        intent: Intent
    ) {
        // Prevent sharing twice
        if (shareStarted) return
        shareStarted = true

        val device = KdeConnect.getInstance().getDevice(id = deviceId)
        if (device == null) {
            Toast.makeText(this, getString(R.string.unknown_device), Toast.LENGTH_LONG ).show()
            finish()
        } else if (!device.isReachable) {
            // Store the URL to be delivered once device becomes online
            val urls = IntentHelper.parseIntentUrls(intent)
            if (urls.isNotEmpty()) {
                storeUrlForFutureDelivery(device, urls.toSet())
            } else {
                Toast.makeText(this, getString(R.string.error_not_reachable), Toast.LENGTH_LONG).show()
            }
            finish()
        } else {
            device.getPlugin<SharePlugin>()?.share(intent) {
                runOnUiThread(this::finish)
            } ?: finish()
        }
    }

    private fun storeUrlForFutureDelivery(
        device: Device,
        urls: Set<String>
    ) {
        val mSharedPrefs = PreferenceManager.getDefaultSharedPreferences(this)
        val key = KEY_UNREACHABLE_URL_LIST + device.deviceId
        val existingUrls = mSharedPrefs.getStringSet(key, null) ?: emptySet()
        mSharedPrefs.edit { putStringSet(key, urls + existingUrls) }
        Toast.makeText(this, getString(R.string.unreachable_share_toast), Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        shareStarted = savedInstanceState?.getBoolean(KEY_SHARE_STARTED) ?: false

        tool(R.string.manifest_label_share) {
            PeerPicker(uiDevices, intentHasUrl, isRefreshing, ::refreshDevicesAction) {
                shareToDeviceAndFinish(it.deviceId, intent)
            }
        }
    }

    override fun onStart() {
        super.onStart()

        val intent = intent
        var deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && deviceId == null) {
            deviceId = intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)
        }

        if (deviceId != null) {
            shareToDeviceAndFinish(deviceId, intent)
        } else {
            KdeConnect.getInstance().addDeviceListChangedCallback("ShareActivity") {
                runOnUiThread { updateDeviceList() }
            }
            BackgroundService.ForceRefreshConnections(context = this) // force a network re-discover
            updateDeviceList()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SHARE_STARTED, shareStarted)
    }

    override fun onStop() {
        KdeConnect.getInstance().removeDeviceListChangedCallback("ShareActivity")
        super.onStop()
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
        private const val KEY_UNREACHABLE_URL_LIST = "key_unreachable_url_list"
        private const val KEY_SHARE_STARTED = "share_started"
    }
}
