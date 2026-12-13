package app.loudness

internal object SettingsPersistenceTest {
    fun gainBounds() {
        for ((saved, expected) in listOf(
            -Float.MAX_VALUE to 0f,
            0f to 0f,
            0.5f to 0.5f,
            Boost.MAX_GAIN_DB to Boost.MAX_GAIN_DB,
            Float.MAX_VALUE to Boost.MAX_GAIN_DB,
            Float.POSITIVE_INFINITY to 0f,
            Float.NEGATIVE_INFINITY to 0f
        )) {
            check(Boost.readSettings(mapOf("gain_db" to saved)).gainDb == expected) {
                "Expected $saved to decode as $expected"
            }
        }
    }

    fun invalidBandCount() {
        val valid = List(Boost.CENTERS.size) { "1" }.joinToString(";")
        for (saved in listOf("", valid.substringAfter(';'), "$valid;", "1;".repeat(10_000))) {
            val decoded = Boost.readSettings(mapOf("bands" to saved))
            check(decoded.bands.contentEquals(FloatArray(Boost.CENTERS.size)))
        }
    }

    fun damagedBandSlots() {
        val tokens = MutableList(Boost.CENTERS.size) { "1.5" }
        tokens[0] = ""
        tokens[1] = "-3.4028235e38"
        tokens[2] = "3.4028235e38"
        tokens[3] = "1e100"
        tokens[tokens.lastIndex] = ""
        val expected = FloatArray(tokens.size) { 1.5f }.apply {
            this[0] = 0f
            this[1] = -Boost.BAND_RANGE_DB
            this[2] = Boost.BAND_RANGE_DB
            this[3] = 0f
            this[lastIndex] = 0f
        }
        check(Boost.readSettings(mapOf("bands" to tokens.joinToString(";"))).bands.contentEquals(expected))
    }

    fun bandRoundTrips() {
        val custom = FloatArray(Boost.CENTERS.size) { (it - 7) / 2f }.apply {
            this[0] = -Boost.BAND_RANGE_DB
            this[lastIndex] = Boost.BAND_RANGE_DB
        }
        for ((name, bands) in Boost.PRESETS + (Boost.CUSTOM to custom)) {
            val decoded = Boost.readSettings(mapOf("preset" to name, "bands" to Boost.encodeBands(bands)))
            check(decoded.preset == name)
            check(decoded.bands.contentEquals(bands)) { "Band gains changed for $name" }
        }
    }

    fun independentDefaults() {
        val first = Boost.readSettings(emptyMap<String, Any>())
        first.bands[0] = Boost.BAND_RANGE_DB
        val second = Boost.readSettings(mapOf("bands" to null, "preset" to null))
        check(second.bands.contentEquals(FloatArray(Boost.CENTERS.size)))
        check(second.preset == "Flat")
    }
}
