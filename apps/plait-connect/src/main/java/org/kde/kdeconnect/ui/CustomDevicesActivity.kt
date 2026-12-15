/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2026 Tanish Ranjan <tanishranjan4@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui

import android.content.Context
import android.os.Bundle
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import app.plait.connect.ui.*
import org.kde.kdeconnect.DeviceHost
import org.kde.kdeconnect.ui.compose.screen.customdevices.CustomDevicesViewModel
import org.kde.kdeconnect_tp.R

class CustomDevicesActivity : AppCompatActivity() {


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val model by viewModels<CustomDevicesViewModel>()
        tool(R.string.custom_devices_settings) { CustomDevices(model) }
    }

    companion object {
        const val KEY_CUSTOM_DEVICE_LIST_PREFERENCE = "device_list_preference"
        const val IP_DELIM = ","

        fun getCustomDeviceList(context: Context): ArrayList<DeviceHost> {
            val prefs = context.getSharedPreferences("${context.packageName}_preferences", MODE_PRIVATE)
            val raw = prefs.getString(KEY_CUSTOM_DEVICE_LIST_PREFERENCE, "") ?: ""
            val list = ArrayList<DeviceHost>()
            if (raw.isNotEmpty()) {
                for (entry in raw.split(IP_DELIM)) {
                    val host = DeviceHost.toDeviceHostOrNull(entry)
                    if (host != null) list.add(host)
                }
            }
            list.sortWith(compareBy { it.toString() })
            return list
        }
    }
}
