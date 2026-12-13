package app.plait.backup

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatSizeTest {
    @Test
    fun sizeUnitsSwitchAtBinaryBoundaries() = withFormatLocale(Locale.US) {
        assertEquals("0.00 KB", formatSize(0))
        assertEquals("1.50 KB", formatSize(1536))
        assertEquals("1024.00 KB", formatSize((1L shl 20) - 1))
        assertEquals("1.00 MB", formatSize(1L shl 20))
        assertEquals("1024.00 MB", formatSize((1L shl 30) - 1))
        assertEquals("1.00 GB", formatSize(1L shl 30))
        assertEquals("8589934592.00 GB", formatSize(Long.MAX_VALUE))
    }

    @Test
    fun sizeUsesTheFormatLocalesDecimalSeparator() = withFormatLocale(Locale.GERMANY) {
        assertEquals("1,50 MB", formatSize(3L shl 19))
    }

    private fun withFormatLocale(locale: Locale, block: () -> Unit) {
        val previous = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.Category.FORMAT, locale)
            block()
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous)
        }
    }
}
