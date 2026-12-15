/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LicenseTextTest {
    @Test fun printLinesWrapAsParagraphs() {
        assertEquals(listOf("free software", "Public License"),
            licenseParagraphs("  free\r\nsoftware\r\n  \r\nPublic\nLicense\n"))
    }

    @Test fun noticesRetainTheirFieldsAndUrls() {
        assertEquals(listOf("1. Group: example", "URL: https://example.org/notice"),
            licenseParagraphs("----\n\n****\n\n1. Group: example\n\nURL: https://example.org/notice\n"))
    }
}
