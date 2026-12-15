/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2018 Erik Duisters <e.duisters1@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.sftp

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.core.content.edit
import androidx.preference.PreferenceGroup
import app.plait.connect.ui.StorageFolders
import kotlinx.serialization.SerializationException
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.ui.PluginSettingsFragment

class SftpSettingsFragment : PluginSettingsFragment() {
    @Composable
    override fun ColumnScope.Preferences(group: PreferenceGroup, version: Int) {
        StorageFolders(group, getStorageInfoList(requireContext(), plugin)) { updated ->
            plugin.preferences.edit {
                putString(getString(SftpPlugin.PREFERENCE_KEY_STORAGE_INFO_LIST), SftpPlugin.StorageInfo.serializeList(updated))
            }
            device.launchBackgroundReloadPluginsFromSettings()
        }
    }

    companion object {
        fun newInstance(pluginKey: String, deviceId: String, layout: Int): SftpSettingsFragment {
            return SftpSettingsFragment().apply {
                setArguments(pluginKey, deviceId, layout)
            }
        }

        fun getStorageInfoList(context: Context, plugin: Plugin): MutableList<SftpPlugin.StorageInfo> {
            val deviceSettings = plugin.preferences
            val jsonString = deviceSettings.getString(context.getString(SftpPlugin.PREFERENCE_KEY_STORAGE_INFO_LIST), null) ?: "[]"

            return try {
                SftpPlugin.StorageInfo.unserializeList(jsonString).toMutableList()
            } catch (e: SerializationException) {
                Log.e("SFTPSettings", "Couldn't load storage info", e)
                ArrayList()
            }
        }
    }
}
