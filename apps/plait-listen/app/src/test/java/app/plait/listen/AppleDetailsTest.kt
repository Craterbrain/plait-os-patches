package app.plait.listen

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AppleDetailsTest {
    private val fileTags = TrackMetadata(title = "Café at midnight", artist = "Beyoncé", album = "First record", art = "fileArt")
    private val candidate = AppleCandidate(1, TrackMetadata(title = "CAFE AT MIDNIGHT", artist = "Beyonce"), 183_000, null)

    @Test fun matchesOnlyNormalizedTitleArtistAndTheInclusiveDurationWindow() {
        assertEquals(candidate, automaticMatch(fileTags, 180_000, listOf(candidate)))
        assertEquals(candidate, automaticMatch(fileTags, 186_000, listOf(candidate)))
        assertNull(automaticMatch(fileTags, 179_999, listOf(candidate)))
        assertNull(automaticMatch(fileTags, 186_001, listOf(candidate)))
        assertNull(automaticMatch(fileTags.copy(artist = "Beyoncé and guests"), 180_000, listOf(candidate)))
        assertNull(automaticMatch(fileTags.copy(title = "Café"), 180_000, listOf(candidate)))
        assertNull(automaticMatch(fileTags, 180_000, listOf(candidate.copy(duration = null))))
        assertNull(automaticMatch(fileTags.copy(artist = null), 180_000, listOf(candidate)))
    }

    @Test fun ambiguityGetsNoAutomaticMatch() {
        val alternate = candidate.copy(id = 2, duration = 180_000)
        assertNull(automaticMatch(fileTags, 181_000, listOf(candidate, alternate)))
        assertEquals(candidate, automaticMatch(fileTags, 180_000, listOf(candidate, candidate)))
    }

    @Test fun overridesWinAndAutomaticFillOnlySuppliesMissingFields() {
        val manual = TrackMetadata(title = "Edited", albumArtist = "Artist credit", explicit = false)
        val effective = fileTags.merged(manual)
        assertEquals("Edited", effective.title)
        assertEquals("Beyoncé", effective.artist)
        assertEquals("First record", effective.album)
        assertEquals("Artist credit", effective.albumArtist)
        assertEquals(false, effective.explicit)
        val proposed = TrackMetadata(title = "Apple title", album = "Apple album", genre = "Soul", explicit = true, art = "apple.jpg", year = 2020)
        val missing = effective.missingFrom(proposed)
        assertEquals(TrackMetadata(genre = "Soul", year = 2020), missing)
        assertEquals(2020, effective.merged(missing).year)
        assertEquals("fileArt", effective.merged(missing).art)
        assertEquals(effective, DetailsJson.decode(DetailsJson.encode(effective)))
    }

    @Test fun fingerprintMatchesKnownIdsAndPathsAndUnambiguousMovedFiles() {
        val original = MediaFingerprint("1", "/old/a.mp3", 1_200, 3_100)
        val row = StoredDetails(original, TrackMetadata(genre = "Rock"))
        val movedSameId = original.copy(path = "/new/a.mp3")
        val rescannedSamePath = original.copy(id = "99")
        val movedAndRescanned = movedSameId.copy(id = "99")
        for (current in listOf(movedSameId, rescannedSamePath, movedAndRescanned)) {
            assertEquals(row, FingerprintMatches(listOf(row), listOf(current)).find(current))
        }
        val replaced = original.copy(size = 1_201)
        assertNull(FingerprintMatches(listOf(row), listOf(replaced)).find(replaced))
    }

    @Test fun fingerprintDoesNotGuessWhenAFileOrAnOverrideHasACollision() {
        val old = MediaFingerprint("1", "/old/a.mp3", 1_200, 3_100)
        val row = StoredDetails(old, TrackMetadata(year = 1990))
        val current = old.copy(id = "8", path = "/new/a.mp3")
        val duplicate = current.copy(id = "9", path = "/new/copy.mp3")
        assertNull(FingerprintMatches(listOf(row), listOf(current, duplicate)).find(current))
        val anotherOverride = row.copy(source = old.copy(id = "2", path = "/old/b.mp3"))
        assertNull(FingerprintMatches(listOf(row, anotherOverride), listOf(current)).find(current))
        assertNull(FingerprintMatches(listOf(row), listOf(old, current)).find(current))
    }

    @Test fun requestsAreQueuedAndSpacedEvenWhenSubmittedTogether() = runBlocking {
        var clock = 1_000L
        val starts = mutableListOf<Long>()
        val gate = AppleRateLimiter({ clock }, { clock += it })
        List(21) { async { gate.request { starts += clock } } }.awaitAll()
        assertEquals(21, starts.size)
        assertTrue(starts.zipWithNext().all { (first, second) -> second - first >= 3_100 })
        assertTrue(starts.last() - starts.first() >= 60_000L)
    }

    @Test fun rateLimitBackoffHoldsTheNextQueuedRequest() = runBlocking {
        var clock = 42L
        val gate = AppleRateLimiter({ clock }, { clock += it })
        gate.request { backOff -> backOff(null) }
        val after = gate.request { clock }
        assertEquals(60_042L, after)
        gate.request { backOff -> backOff(120_000L) }
        assertEquals(183_142L, gate.request { clock })
    }
}
