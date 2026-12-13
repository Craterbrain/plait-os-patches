package app.loudness

object SettingsTest {
    @JvmStatic
    fun main(args: Array<String>) {
        val tests = listOf(
            ::readSettings,
            SettingsPersistenceTest::gainBounds,
            SettingsPersistenceTest::invalidBandCount,
            SettingsPersistenceTest::damagedBandSlots,
            SettingsPersistenceTest::bandRoundTrips,
            SettingsPersistenceTest::independentDefaults,
            EqMathTest::cutoffFrequencies,
            EqMathTest::nearestBand,
            EqMathTest::snappedGain,
            EqMathTest::frequencyLabels
        )
        tests.forEach { test ->
            try {
                test()
            } catch (failure: IllegalStateException) {
                throw AssertionError("${test.name} failed", failure)
            }
        }
        println("${tests.size} JVM tests passed")
    }

    private fun readSettings() {
        val defaults = Boost.readSettings(emptyMap<String, Any>())
        val wrongTypes = Boost.readSettings(mapOf(
            "processing" to "false",
            "eq_on" to 0,
            "gain_on" to "false",
            "gain_db" to "7",
            "bands" to 2,
            "preset" to false
        ))
        check(defaults.processing && defaults.eqOn && defaults.gainOn)
        check(wrongTypes.processing && wrongTypes.eqOn && wrongTypes.gainOn)
        check(wrongTypes.gainDb == defaults.gainDb && wrongTypes.preset == defaults.preset)
        check(wrongTypes.bands.contentEquals(defaults.bands))

        val savedBands = List(Boost.CENTERS.size) { index ->
            when (index) {
                0 -> "20"
                1 -> "-20"
                2 -> "NaN"
                3 -> "Infinity"
                4 -> "invalid"
                5 -> "-1.91" // Preserve the precision of existing presets.
                else -> "0"
            }
        }.joinToString(";")
        val decoded = Boost.readSettings(mapOf(
            "processing" to false,
            "eq_on" to false,
            "gain_on" to false,
            "gain_db" to 12f,
            "bands" to savedBands,
            "preset" to Boost.CUSTOM
        ))
        val expectedBands = FloatArray(Boost.CENTERS.size).apply {
            this[0] = 12f
            this[1] = -12f
            this[5] = -1.91f
        }
        check(!decoded.processing && !decoded.eqOn && !decoded.gainOn)
        check(decoded.gainDb == 11f && decoded.preset == Boost.CUSTOM)
        check(decoded.bands.contentEquals(expectedBands))
        check(Boost.readSettings(mapOf("gain_db" to Float.NaN)).gainDb == 0f)
        check(Boost.readSettings(mapOf("bands" to "1;2")).bands.contentEquals(defaults.bands))
    }
}
