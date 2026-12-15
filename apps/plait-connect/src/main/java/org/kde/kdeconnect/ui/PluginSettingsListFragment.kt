/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2018 Erik Duisters <e.duisters1@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import app.plait.connect.ui.pluginList
import org.kde.kdeconnect.KdeConnect

class PluginSettingsListFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        val device = KdeConnect.getInstance().getDevice(requireArguments().getString(ARG_DEVICE_ID)!!)
        if (device == null) {
            requireActivity().finish()
            return null
        }
        return pluginList(device, (requireActivity() as PluginSettingsActivity)::onStartPluginSettingsFragment)
    }

    companion object {
        private const val ARG_DEVICE_ID = "deviceId"

        fun newInstance(deviceId: String): PluginSettingsListFragment {
            return PluginSettingsListFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_DEVICE_ID, deviceId)
                }
            }
        }
    }
}
