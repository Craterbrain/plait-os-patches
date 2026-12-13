package app.plait.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryEntryTest {
    @Test
    fun persistedHistoryKeepsOrderCountsAndTargets() {
        val entries = listOf(
            HistoryEntry(Long.MAX_VALUE, Flow.DELETE, 2, 3, listOf("com.example.app", Personal.SMS.target)),
            HistoryEntry(42L, Flow.RESTORE, 0, Int.MAX_VALUE, emptyList()),
            HistoryEntry(0L, Flow.BACKUP, 1, 1, listOf("org.example.notes")),
        )
        val encoded = HistoryEntry.encode(entries)
        assertEquals("${Long.MAX_VALUE}|DELETE|2|3|com.example.app,${Personal.SMS.target}\n" +
            "42|RESTORE|0|${Int.MAX_VALUE}|\n0|BACKUP|1|1|org.example.notes", encoded)
        assertEquals(entries, HistoryEntry.decode(encoded))
    }

    @Test
    fun malformedOrUnknownRowsDoNotDiscardValidHistory() {
        val stored = """
            42|BACKUP|1|2|com.example
            43|EXPORT|1|1|com.example
            44|RESTORE|1|2
            9223372036854775808|BACKUP|1|1|com.example
            45|DELETE|oops|1|com.example
            46|RESTORE|1|2147483648|com.example
            47|RESTORE|0|0|
        """.trimIndent().replace("\n", "\r\n")
        assertEquals(listOf(
            HistoryEntry(42L, Flow.BACKUP, 1, 2, listOf("com.example")),
            HistoryEntry(47L, Flow.RESTORE, 0, 0, emptyList()),
        ), HistoryEntry.decode(stored))
    }

    @Test
    fun emptyHistoryRoundTrips() {
        assertEquals("", HistoryEntry.encode(emptyList()))
        assertEquals(emptyList<HistoryEntry>(), HistoryEntry.decode(""))
    }
}
