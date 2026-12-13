package app.loudness

import java.util.Locale
import kotlin.math.abs

internal object EqMathTest {
    fun cutoffFrequencies() {
        val centers = Boost.CENTERS
        val cutoffs = centers.indices.map(Boost::cutoffHz)
        check(abs(cutoffs.first() - 31.622776f) < 0.001f)
        check(cutoffs.last() == 20_000f)
        for (index in 0 until centers.lastIndex) {
            val cutoff = cutoffs[index]
            check(cutoff > centers[index] && cutoff < centers[index + 1])
            check(abs(cutoff / centers[index] - centers[index + 1] / cutoff) < 0.0001f)
        }
    }

    fun nearestBand() {
        fun bandAt(x: Float) = nearestEqBand(x, left = 20f, width = 140f, bandCount = 15)
        check(bandAt(-Float.MAX_VALUE) == 0)
        check(bandAt(20f) == 0)
        check(bandAt(25f) == 0)
        check(bandAt(25.01f) == 1)
        check(bandAt(90f) == 7)
        check(bandAt(155f) == 13)
        check(bandAt(155.01f) == 14)
        check(bandAt(160f) == 14)
        check(bandAt(10_000f) == 14)
        check(bandAt(Float.MAX_VALUE) == 14)
    }

    fun snappedGain() {
        fun gainAt(y: Float) = snappedEqGain(y, centerY = 100f, height = 96f)
        check(gainAt(-Float.MAX_VALUE) == 12f)
        check(gainAt(52f) == 12f)
        check(gainAt(97f) == 1f)
        check(gainAt(98f) == 0.5f)
        check(gainAt(100f) == 0f)
        check(gainAt(101f) == 0f)
        check(gainAt(102f) == -0.5f)
        check(gainAt(148f) == -12f)
        check(gainAt(Float.MAX_VALUE) == -12f)
    }

    fun frequencyLabels() {
        val previous = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.US)
            check(formatEqFrequency(25f) == "25")
            check(formatEqFrequency(999f) == "999")
            check(formatEqFrequency(1000f) == "1k")
            check(formatEqFrequency(1600f) == "1.6k")
            check(formatEqFrequency(16_000f) == "16k")

            Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY)
            check(formatEqFrequency(1600f) == "1,6k")
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous)
        }
    }
}
