/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2019 Juan David Vega <jdvr.93@hotmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.plait.connect.ui.*
import org.kde.kdeconnect.helpers.TrustedNetworkHelper
import org.kde.kdeconnect_tp.R

class TrustedNetworksActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val helper = TrustedNetworkHelper(applicationContext)
        tool(R.string.trusted_networks) { TrustedNetworks(helper) }
    }
}
