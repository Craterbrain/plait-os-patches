package app.plait.listen

import org.junit.Assert.assertEquals
import org.junit.Test

class BookJumpTest {
    private val parts = listOf(60_000L, 10_000L, 80_000L)

    @Test fun goesForwardThirtySecondsAcrossParts() {
        assertEquals(2 to 15_000L, bookJump(parts, 0, 55_000, 30_000))
    }

    @Test fun goesBackFifteenSecondsAcrossParts() {
        assertEquals(0 to 57_000L, bookJump(parts, 2, 2_000, -15_000))
    }

    @Test fun stopsAtTheEndsOfTheBook() {
        assertEquals(0 to 0L, bookJump(parts, 0, 5_000, -15_000))
        assertEquals(2 to 80_000L, bookJump(parts, 2, 72_000, 30_000))
    }

    @Test fun resumesAtTheNextPartAfterAnEndOfChapterStop() {
        val ids = listOf("part 1", "part 2", "part 3")
        assertEquals(1 to 0L, bookResume(ids, parts, BookState(partId = "part 1", offset = 60_000)))
        assertEquals(1 to 1_500L, bookResume(ids, parts, BookState(partId = "part 2", offset = 1_500)))
    }

    @Test fun resetsFinishedBooksAndMissingParts() {
        val ids = listOf("part 1", "part 2", "part 3")
        assertEquals(0 to 0L, bookResume(ids, parts, BookState(partId = "part 3", offset = 72_000, finished = true)))
        assertEquals(0 to 0L, bookResume(ids, parts, BookState(partId = "removed part", offset = 15_000)))
    }
}
