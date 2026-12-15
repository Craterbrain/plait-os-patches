/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect_tp.R

class PluginSettingsActivity : AppCompatActivity() {
    private lateinit var settingsDeviceId: String

    public override fun onCreate(savedInstanceState: Bundle?) {
        settingsDeviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
            ?: throw RuntimeException("You must start DeviceSettingActivity using an intent that has a $EXTRA_DEVICE_ID extra")

        // Don't restore a specific plugin settings fragment if the device is no longer connected
        val deviceReachable = KdeConnect.getInstance().getDevice(settingsDeviceId)?.isReachable == true
        super.onCreate(if (deviceReachable) savedInstanceState else null)

        enableEdgeToEdge()
        setContentView(FrameLayout(this).apply { id = R.id.fragmentPlaceHolder })

        var fragment = supportFragmentManager.findFragmentById(R.id.fragmentPlaceHolder)
        if (fragment == null) {
            val pluginKey = intent.getStringExtra(EXTRA_PLUGIN_KEY)
            if (pluginKey != null) {
                fragment = KdeConnect.getInstance().getDevice(settingsDeviceId)
                    ?.getPluginIncludingWithoutPermissions(pluginKey)
                    ?.getSettingsFragment(this)
            }
            if (fragment == null) {
                fragment = PluginSettingsListFragment.newInstance(settingsDeviceId)
            }

            supportFragmentManager
                .beginTransaction()
                .add(R.id.fragmentPlaceHolder, fragment)
                .commit()
        }
    }

    fun onStartPluginSettingsFragment(plugin: Plugin) {
        title = getString(R.string.plugin_settings_with_name, plugin.displayName)

        val fragment = plugin.getSettingsFragment(this)

        supportFragmentManager
            .beginTransaction()
            .setCustomAnimations(
                R.anim.slide_in_right,
                R.anim.slide_out_left,
                R.anim.slide_in_left,
                R.anim.slide_out_right
            )
            .replace(R.id.fragmentPlaceHolder, fragment)
            .addToBackStack(null)
            .commit()
    }


    companion object {
        const val EXTRA_DEVICE_ID: String = "deviceId"
        const val EXTRA_PLUGIN_KEY: String = "pluginKey"

        fun createIntent(context: Context, deviceId: String, pluginKey: String? = null): Intent =
            Intent(context, PluginSettingsActivity::class.java).apply {
                putExtra(EXTRA_DEVICE_ID, deviceId)
                pluginKey?.let { putExtra(EXTRA_PLUGIN_KEY, it) }
            }
    }
}
