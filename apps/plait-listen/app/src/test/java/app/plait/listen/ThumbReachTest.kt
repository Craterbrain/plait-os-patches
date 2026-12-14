package app.plait.listen

import app.plait.design.*
import org.junit.Assert.*
import org.junit.Test

class ThumbReachTest {
    @Test fun topAndBottomLoseExactlyTheSamePixelsIncludingRounding() {
        for ((chips, mini, bar, barRange) in listOf(
            listOf(40, 64, 80, 24),
            listOf(53, 85, 106, 32),
            listOf(90, 144, 180, 54),
            listOf(105, 168, 210, 63),
        )) {
            for (pixel in 0..chips) {
                val (top, player, nav) = collapseHeights(pixel + .25f, chips, mini, bar, barRange)
                assertEquals(chips - top, mini + bar - (player + nav))
            }
        }
        assertEquals(listOf(40, 64, 80), collapseHeights(0f, 40, 64, 80, 24))
        assertEquals(listOf(0, 48, 56), collapseHeights(40f, 40, 64, 80, 24))
    }

    @Test fun quickReturnReversesImmediatelyEvenMidListAndAlwaysOpensAtTop() {
        val collapsed = collapseAfterScroll(0f, -200f, 40)
        assertEquals(40f, collapsed, 0f)
        assertEquals(33.5f, collapseAfterScroll(collapsed, 6.5f, 40), 0f)
        assertEquals(38.5f, collapseAfterScroll(33.5f, -5f, 40), 0f)
        assertEquals(0f, collapseAfterScroll(38.5f, 1f, 40, atTop = true), 0f)
    }

    @Test fun settleUsesNearestEndpointIn150Milliseconds() {
        assertEquals(0f, collapseTarget(19f, 40), 0f)
        assertEquals(40f, collapseTarget(21f, 40), 0f)
        assertEquals(150, COLLAPSE_SETTLE_MS)
    }

    @Test fun originFirstThenBestMatchWithFourRowsAndAFullDrillDown() {
        val matches = mapOf(
            LibrarySection.Music to listOf(90, 71, 95, 60, 81, 52),
            LibrarySection.Books to listOf(8, 7),
            LibrarySection.Podcasts to listOf(200, 15, 9, 8, 7),
            LibrarySection.Playlists to emptyList(),
        )
        val sections = rankSearchSections(matches, LibrarySection.Books, null) { it }
        assertEquals(listOf(LibrarySection.Books, LibrarySection.Podcasts, LibrarySection.Music), sections.map { it.category })
        assertEquals(listOf(95, 90, 81, 71), sections.last().rows)
        assertEquals(6, sections.last().count)
        val music = rankSearchSections(matches, LibrarySection.Books, LibrarySection.Music) { it }.single()
        assertEquals(listOf(95, 90, 81, 71, 60, 52), music.rows)
        assertEquals(LibrarySection.Podcasts, rankSearchSections(matches, LibrarySection.Playlists, null) { it }.first().category)
    }

    @Test fun titleMatchRanksAheadOfAMetadataMatch() {
        val words = parseFilter("radio").words
        val text = FilterText(mapOf(TextField.Artist to "Radiohead"))
        assertTrue(searchMatchScore("Radio", text, words) > searchMatchScore("Creep", text, words))
    }
}
