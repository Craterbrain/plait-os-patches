package app.plait.listen

import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    @Test fun exemptsPrivateLoopbackLinkLocalCarrierGradeNatAndUniqueLocalAddresses() {
        for (host in listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.1",
            "100.64.0.1", "100.127.255.254", "127.1.2.3", "169.254.4.5",
            "[::1]", "[fe80::1]", "[fe80::1%25wlan0]", "[fc00::1]", "[fd12:3456::1]")
        ) {
            assertFalse(host, needsPlainHttpWarning("http://$host:4533"))
        }
    }

    @Test fun warnsForPublicAddressesIncludingAddressesJustOutsidePrivateRanges() {
        for (host in listOf("8.8.8.8", "11.0.0.1", "172.15.255.254", "172.32.0.1", "192.169.0.1",
            "100.63.255.254", "100.128.0.1", "[2606:4700::1111]")
        ) {
            assertTrue(host, needsPlainHttpWarning("http://$host"))
        }
    }

    @Test fun skipsDnsForHttpsLocalhostAndRecognizedLocalSuffixes() {
        for (url in listOf("https://server.example", "http://localhost", "http://navidrome.LOCAL.",
            "http://music.home.ts.net")
        ) {
            assertFalse(url, needsPlainHttpWarning(url) { error("Unexpected DNS lookup") })
        }
    }

    @Test fun resolvesOnceAndWarnsForPublicMixedOrUnresolvedHosts() {
        var lookups = 0
        val private = InetAddress.getByName("192.168.1.2")
        val public = InetAddress.getByName("8.8.8.8")
        assertFalse(needsPlainHttpWarning("http://shelf.example:8096") {
            assertEquals("shelf.example", it)
            lookups++
            arrayOf(private)
        })
        assertEquals(1, lookups)
        assertTrue(needsPlainHttpWarning("http://public.example") { arrayOf(public) })
        assertTrue(needsPlainHttpWarning("http://mixed.example") { arrayOf(private, public) })
        assertTrue(needsPlainHttpWarning("http://unresolved") { throw UnknownHostException(it) })
        assertTrue(needsPlainHttpWarning("http://empty.example") { emptyArray() })
    }
    @Test fun preventsServerCleartextOutsidePrivateNetworks() {
        val private = InetAddress.getByName("192.168.1.2")
        val public = InetAddress.getByName("8.8.8.8")
        val url = java.net.URI("http://music.example.local:8096/oauth?state=test")
        assertTrue(serverTransportAllowed(url) { arrayOf(private) })
        assertFalse(serverTransportAllowed(url) { arrayOf(public) })
        assertFalse(serverTransportAllowed(url) { arrayOf(private, public) })
        assertTrue(serverTransportAllowed(java.net.URI("https://public.example")) { error("No DNS lookup needed") })
    }

}
