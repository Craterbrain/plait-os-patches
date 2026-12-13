package app.plait.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkEdgeCasesTest {
    @Test fun distinguishesTracerouteRepliesFromExpiredAndSilentHops() {
        assertEquals(Hop(1, "2001:db8::1"), Trace.probeResult(1, "From 2001:db8::1: icmp_seq=1 Time exceeded"))
        assertEquals(Hop(2, "router.test"), Trace.probeResult(2, "From router.test icmp_seq=1 Time to live exceeded"))
        assertEquals(Hop(3, "target.test", reached = true),
            Trace.probeResult(3, "64 bytes from target.test (192.0.2.1): icmp_seq=1 ttl=61 time=1 ms"))
        assertEquals(Hop(4, null), Trace.probeResult(4, ""))
    }

    @Test fun limitsSplittingTheEntireIpv4Space() {
        val network = Cidr.parseV4("0.0.0.0/0")!!
        assertEquals(listOf("0.0.0.0/32", "0.0.0.1/32", "0.0.0.2/32"), Cidr.split(network, 32, limit = 3))
        assertTrue(Cidr.split(network, 32, limit = 0).isEmpty())
        assertTrue(Cidr.split(network, 33).isEmpty())
    }

    @Test fun compressesIpv6WithFirstLongestRunAndRoundTrips() {
        val value = Cidr.toBig("2001:0:0:1:0:0:2:3")
        val compressed = Cidr.compress(value!!)
        assertEquals("2001::1:0:0:2:3", compressed)
        assertEquals(value, Cidr.toBig(compressed))
        val entireSpace = Cidr.parseV6("ffff::1/0")!!
        assertEquals("::", entireSpace.network)
        assertEquals("340282366920938463463374607431768211456", entireSpace.total)
    }

    @Test fun recognizesLocallyAdministeredMacsAndToleratesMissingPrefixes() {
        assertTrue(Oui.randomized("02:00:00:00:00:00"))
        assertFalse(Oui.randomized("01:00:00:00:00:00"))
        for (mac in listOf("", "2", "zz:00:00:00:00:00")) assertFalse(Oui.randomized(mac))
    }

    @Test fun rejectsMalformedTlsTargetsAndHonorsPortBoundaries() {
        assertEquals("example.test" to 1, Tls.target("example.test:1"))
        assertEquals("::1" to 65535, Tls.target("[::1]:65535"))
        assertEquals("::1" to 8443, Tls.target("[::1]", defaultPort = 8443))
        for (input in listOf(":443", "host:0", "host:65536", "[::1", "[]", "[::1]extra", "[::1]:", "[::1]:abc")) {
            assertNull(input, Tls.target(input))
        }
    }

    @Test fun keepAliveAtTcpSequenceWrapIsNotARetransmission() {
        val flow = Flow("TCP", "192.0.2.1", 12345, "192.0.2.2", 443)
        assertFalse(flow.repeats(true, 0xfffffffeL, 1, Dissection.SYN))
        assertFalse(flow.repeats(true, 0xffffffffL, 1, Dissection.ACK))
        assertTrue(flow.repeats(true, 0xfffffffeL, 2, Dissection.ACK))
        assertFalse(flow.repeats(true, 0, 2, Dissection.ACK))
    }
}
