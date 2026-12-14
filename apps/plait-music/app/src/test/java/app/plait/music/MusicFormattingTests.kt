package app.plait.music

import java.util.Locale

internal object MusicFormattingTests {
    fun run(): Int {
        val tests = listOf(
            ::formatsElapsedTimeAtUnitBoundaries,
            ::formatsElapsedTimeUsingTheCurrentLocale,
            ::formatsSongCounts,
            ::filtersMissingMetadata,
            ::recognizesMimeAliasesAndPreservesUnknownValues,
        )
        val original = Locale.getDefault()
        val originalFormat = Locale.getDefault(Locale.Category.FORMAT)
        val originalDisplay = Locale.getDefault(Locale.Category.DISPLAY)
        try {
            Locale.setDefault(Locale.US)
            tests.forEach { it() }
        } finally {
            Locale.setDefault(original)
            Locale.setDefault(Locale.Category.FORMAT, originalFormat)
            Locale.setDefault(Locale.Category.DISPLAY, originalDisplay)
        }
        return tests.size
    }

    private fun formatsElapsedTimeAtUnitBoundaries() {
        check(elapsedTime(Long.MIN_VALUE) == "0:00")
        check(elapsedTime(999) == "0:00")
        check(elapsedTime(1_000) == "0:01")
        check(elapsedTime(59_999) == "0:59")
        check(elapsedTime(60_000) == "1:00")
        check(elapsedTime(3_599_999) == "59:59")
        check(elapsedTime(3_600_000) == "1:00:00")
        check(elapsedTime(Long.MAX_VALUE) == "2562047788015:12:55")
    }

    private fun formatsElapsedTimeUsingTheCurrentLocale() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            check(elapsedTime(65_000) == "١:٠٥")
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun formatsSongCounts() {
        check(songCount(0) == "0 songs")
        check(songCount(1) == "1 song")
        check(songCount(2) == "2 songs")
        check(songCount(Int.MAX_VALUE) == "2147483647 songs")
    }

    private fun filtersMissingMetadata() {
        for (value in listOf(null, "", " \t\n", "<unknown>")) check(value.knownMetadata() == null)
        check("Unknown Artist".knownMetadata() == "Unknown Artist")
        check("  Live  ".knownMetadata() == "  Live  ")
    }

    private fun recognizesMimeAliasesAndPreservesUnknownValues() {
        check(formatName("AuDiO/X-M4A") == "AAC (M4A)")
        check(formatName("application/ogg") == "Ogg")
        check(formatName("audio/x-flac") == "FLAC")
        check(formatName("audio/wav") == "WAV")
        check(formatName("Audio/Custom") == "Audio/Custom")
        check(formatName("") == "")
    }
}
