/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test

/** Catch upstream additions which would otherwise silently become inert SettingsRows. */
class PreferenceXmlTest {
    @Test fun everyPluginPreferenceHasARenderer() {
        val supported = setOf(
            "PreferenceScreen", "androidx.preference.PreferenceScreen", "PreferenceCategory",
            "org.kde.kdeconnect.helpers.LongSummaryPreferenceCategory", "SwitchPreference",
            "SeekBarPreference", "ListPreference", "EditTextPreference", "Preference",
            "org.kde.kdeconnect.plugins.sftp.StoragePreference"
        )
        val files = File("src/main/res/xml").listFiles().orEmpty().filter { "_preferences" in it.name }
        assertTrue(files.isNotEmpty())
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for (file in files) {
            val nodes = parser.parse(file).getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val type = nodes.item(i).nodeName
                assertTrue("Add a Plait control for $type in $file", type in supported)
            }
        }
    }
}
