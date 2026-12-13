package app.plait.scan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DnsQueryTest {
    @Test fun encodesQuestionAndEdnsFlagsInNetworkByteOrder() {
        val query = Dns.buildQuery(0xabcd, "a.test", 257, recurse = true, dnssec = true)
        val expected = "abcd 0100 0001 0000 0000 0001 0161047465737400 0101 0001 00 0029 04d0 00008000 0000"
        assertArrayEquals(expected.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray(), query)
    }

    @Test fun rootQuestionRoundTripsWithNoRecursionOrDnssec() {
        val query = Dns.buildQuery(0, "", 1, recurse = false, dnssec = false)
        assertEquals(0, query[12].toInt())
        assertArrayEquals(ByteArray(4), query.copyOfRange(22, 26))
        assertArrayEquals(query, Dns.buildQuery(0, ".", 1, recurse = false, dnssec = false))
        val decoded = Dns.parse(query, "test", 0, false)
        assertEquals("NOERROR", decoded.rcodeName)
        assertEquals(emptyList<String>(), decoded.flags)
        assertEquals(emptyList<Dns.Record>(), decoded.additional)
    }

    @Test fun wireNameAtMaximumLengthRoundTrips() {
        val name = listOf(63, 63, 63, 61).joinToString(".") { "a".repeat(it) }
        val query = Dns.buildQuery(0, name, 1, recurse = false, dnssec = false)
        assertEquals(12 + 255 + 4 + 11, query.size)
        assertEquals(emptyList<Dns.Record>(), Dns.parse(query, "test", 0, false).answers)
    }

    @Test fun rejectsNamesThatCannotBeEncodedAsDnsQuestions() {
        for (name in listOf("a..test", "é".repeat(32), List(4) { "a".repeat(63) }.joinToString("."))) {
            assertThrows(name, Dns.DnsException::class.java) {
                Dns.buildQuery(0, name, 1, recurse = false, dnssec = false)
            }
        }
    }
}
