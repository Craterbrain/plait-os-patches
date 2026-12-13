package app.plait.broker

import app.plait.broker.grants.GrantStore
import org.junit.Assert.assertEquals
import org.junit.Test

class GrantAuditTest {
    @Test fun auditLinesRoundTripWithoutInjectingNewEntries() {
        val first = GrantStore.logLine(Long.MAX_VALUE, "issued|backup\r\n0|forged")
        val second = GrantStore.logLine(Long.MIN_VALUE, "")
        assertEquals(
            listOf(Long.MAX_VALUE to "issued|backup  0|forged", Long.MIN_VALUE to ""),
            GrantStore.parseLog("$first\n$second"),
        )
    }

    @Test fun skipsMalformedAndOverflowingTimesWhileKeepingStoredOrder() {
        assertEquals(
            listOf(2L to "first", 3L to "second"),
            GrantStore.parseLog("2|first\r\n\nmissing separator\n|empty\n9223372036854775808|overflow\n3|second\n"),
        )
        assertEquals(emptyList<Pair<Long, String>>(), GrantStore.parseLog(""))
    }
}
