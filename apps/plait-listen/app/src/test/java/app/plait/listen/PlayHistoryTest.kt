package app.plait.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayHistoryTest {
    @Test fun countsHalfOfSongOnce() {
        val listening = TrackListening()
        assertNull(listening.listen(49_999, 100_000))
        assertEquals(HistoryEvent.Play, listening.listen(1, 100_000))
        assertNull(listening.listen(50_000, 100_000))
    }

    @Test fun countsFourMinutesForLongOrUnknownDuration() {
        for (duration in listOf(600_000L, 0L)) {
            val listening = TrackListening()
            assertNull(listening.listen(239_999, duration))
            assertEquals(HistoryEvent.Play, listening.listen(1, duration))
        }
    }

    @Test fun ignoresEarlyAutomaticTransitionsAndEntriesNeverPlayed() {
        val listening = TrackListening()
        assertNull(listening.leave(position = 0, manually = true))
        listening.listen(300, 120_000)
        assertNull(listening.leave(position = 300, manually = false))
        assertEquals(HistoryEvent.Skip, listening.leave(position = 29_999, manually = true))
        assertNull(listening.leave(position = 30_000, manually = true))
    }

    @Test fun leavingShortSongAfterItsPlayThresholdDoesNotAlsoCountAsSkip() {
        val listening = TrackListening()
        assertEquals(HistoryEvent.Play, listening.listen(5_000, 10_000))
        assertNull(listening.leave(position = 5_000, manually = true))
    }
}
