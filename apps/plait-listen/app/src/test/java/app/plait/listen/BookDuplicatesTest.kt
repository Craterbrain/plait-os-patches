package app.plait.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BookDuplicatesTest {
    @Test fun titleKeyDropsEditionNoise() {
        assertEquals(duplicateTitleKey("Harry Potter and the Chamber of Secrets"),
            duplicateTitleKey("Harry Potter and the Chamber of Secrets, Book 2"))
        assertEquals(duplicateTitleKey("12 Rules for Life"), duplicateTitleKey("12 Rules for Life (Unabridged)"))
        assertNotEquals(duplicateTitleKey("Dune"), duplicateTitleKey("Dune Messiah"))
    }

    @Test fun localCopyWinsAndServerDuplicatesFold() {
        val merges = duplicateMerges(listOf(
            DuplicateCandidate("abs:hp", "Harry Potter and the Chamber of Secrets", "J.K. Rowling", 30_100_000, 3),
            DuplicateCandidate("local-hp", "Harry Potter and the Chamber of Secrets, Book 2", null, 30_000_000, 0),
            DuplicateCandidate("abs:f1", "Five Families", "Selwyn Raab", 50_000_000, 3),
            DuplicateCandidate("abs:f2", "Five Families", "Selwyn Raab", 50_000_000, 2),
            DuplicateCandidate("abs:x", "Five Families", "Someone Else", 50_000_000, 3),
        ))
        assertEquals(mapOf("abs:hp" to "local-hp", "abs:f1" to "abs:f2"), merges)
    }

    @Test fun differentLengthsStaySeparate() {
        assertEquals(emptyMap<String, String>(), duplicateMerges(listOf(
            DuplicateCandidate("a", "Alaska", "James A. Michener", 10_000_000, 3),
            DuplicateCandidate("b", "Alaska", "James A. Michener", 20_000_000, 3),
        )))
    }

    @Test fun positionMapsAcrossParts() {
        assertEquals(2 to 500L, mapBookPosition(listOf(3_000), 0, 2_500, listOf(1_000, 1_000, 1_000)))
        assertEquals(0 to 2_500L, mapBookPosition(listOf(1_000, 1_000, 1_000), 2, 500, listOf(3_000)))
    }
}
