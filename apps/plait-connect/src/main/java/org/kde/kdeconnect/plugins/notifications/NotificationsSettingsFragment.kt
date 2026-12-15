/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2015 Vineet Garg <grg.vineet@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.notifications

import android.Manifest
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.core.content.getSystemService
import app.plait.connect.ui.NotificationFilter
import org.kde.kdeconnect.ui.PluginSettingsFragment
import org.kde.kdeconnect_tp.R

class NotificationsSettingsFragment : PluginSettingsFragment() {
    @Composable
    override fun Extras() {
        val context = requireContext().applicationContext
        NotificationFilter(AppDatabase.getInstance(context)) {
            val pm = context.packageManager
            val apps = pm.getInstalledApplications(0).toMutableList()
            try {
                val launcher = context.getSystemService<LauncherApps>()
                context.getSystemService<UserManager>()?.userProfiles?.forEach { profile ->
                    if (profile != Process.myUserHandle()) {
                        launcher?.getActivityList(null, profile)?.forEach { apps.add(it.applicationInfo) }
                    }
                }
            } catch (e: Exception) {
                Log.e("NotificationFilter", "Failed to get apps from work profile", e)
            }
            apps.distinctBy { it.packageName }.filter { canPostNotifications(pm, it) }
                .map { it.packageName to it.loadLabel(pm).toString() }.sortedBy { it.second.lowercase() }
        }
    }

    private fun canPostNotifications(packageManager: PackageManager, appInfo: ApplicationInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || appInfo.targetSdkVersion < Build.VERSION_CODES.TIRAMISU) {
            return true
        }

        return try {
            val packageInfo = packageManager.getPackageInfo(
                appInfo.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )

            val requestedPermissions = packageInfo.requestedPermissions ?: return false
            requestedPermissions.contains(Manifest.permission.POST_NOTIFICATIONS)
        } catch (_: PackageManager.NameNotFoundException) {
            // Fail open: this is expected for apps installed only in another profile (e.g. work profile)
            true
        }
    }

    companion object {
        fun newInstance(pluginKey: String, deviceId: String): NotificationsSettingsFragment {
            return NotificationsSettingsFragment().apply {
                setArguments(pluginKey, deviceId, R.xml.notificationsplugin_preferences)
            }
        }
    }
}
