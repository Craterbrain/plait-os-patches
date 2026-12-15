/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui.about

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.plait.connect.ui.*
import org.kde.kdeconnect_tp.R

/** Thanks to the creators of KDE Connect for Android, with all of its authors and links (from About). */
class AcknowledgementsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tool(R.string.connect_acknowledgements) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Acknowledgements(applicationAboutData, ::openUrl)
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.replace("&amp;", "&").toUri()))
        } catch (_: android.content.ActivityNotFoundException) {
            // The device may have no browser or mail handler.
        }
    }
}
