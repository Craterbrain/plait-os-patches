/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2021 Maxim Leshchenko <cnmaks90@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.about

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import app.plait.connect.ui.*
import org.kde.kdeconnect_tp.R

class AboutFragment : Fragment() {
    companion object {
        fun newInstance(): Fragment = AboutFragment()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
        settingsView(getString(R.string.about)) {
            AboutConnect(applicationAboutData,
                licenses = { startActivity(Intent(requireContext(), LicensesActivity::class.java)) },
                community = { startActivity(Intent(requireContext(), AboutKDEActivity::class.java)) },
                acknowledgements = { startActivity(Intent(requireContext(), AcknowledgementsActivity::class.java)) })
        }

    private fun openUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.replace("&amp;", "&").toUri())
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            // The device may have no browser or mail handler.
        }
    }

}
