package app.plait.shares

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressAndPathTest {
    @Test fun parsesPortLowerBoundAndUnbracketedIpv6() {
        assertEquals("nas" to 1, Server.parseAddress("  smb://nas:1/share  "))
        assertEquals("fe80::1%eth0" to 0, Server.parseAddress("fe80::1%eth0"))
        assertEquals("fe80::1%eth0" to 65535, Server.parseAddress("[fe80::1%eth0]:65535"))
    }

    @Test fun rejectsMissingHostsWhitespaceAndOverflowingPorts() {
        for (address in listOf("", "   ", "smb:///Media", "nas local", "nas\u0000", "nas:", "nas:2147483648", "[]", "[nas]")) {
            assertNull(address, Server.parseAddress(address))
        }
    }

    @Test fun explicitPortsOverrideProtocolDefaults() {
        val defaults = mapOf(Protocol.SMB to 445, Protocol.NFS to 2049, Protocol.SFTP to 22,
            Protocol.FTP to 21, Protocol.WEBDAV to 443)
        for ((protocol, port) in defaults) {
            assertEquals(port, Server("nas", protocol = protocol).effectivePort)
            assertEquals("nas", Server("nas", port, protocol = protocol).address)
            assertEquals(1, Server("nas", 1, protocol = protocol).effectivePort)
        }
        val dav = Server("nas", protocol = Protocol.WEBDAV, tls = false)
        assertEquals(80, dav.effectivePort)
        assertEquals("nas:8080", dav.copy(port = 8080).address)
    }

    @Test fun shareTitlesFallBackAndSummariesUseProtocolCredentials() {
        val share = Share("id", Server("nas"), "Media", "  ")
        assertEquals("Media", share.title)
        assertEquals("Photos", share.copy(label = "Photos").title)
        assertEquals("nas · Guest", share.summary)
        assertEquals("nas · alex", share.copy(server = share.server.copy(login = Login("alex"))).summary)
        assertEquals("nas · NFS · user ID 0",
            share.copy(server = share.server.copy(protocol = Protocol.NFS, login = Login(uid = 0))).summary)
        assertEquals("nas · SFTP", share.copy(server = share.server.copy(protocol = Protocol.SFTP)).summary)
        assertEquals("nas · SFTP · alex",
            share.copy(server = share.server.copy(protocol = Protocol.SFTP, login = Login("alex"))).summary)
    }

    @Test fun extractsShareOrFullExportFromTypedAddress() {
        assertEquals("Media", shareInAddress("  \\\\nas\\Media\\Photos  ", nfs = false))
        assertEquals("Media", shareInAddress("smb://nas/Media/Photos", nfs = false))
        assertEquals("/exports/home", shareInAddress("nfs://[::1]:2049/exports/home", nfs = true))
        assertEquals("", shareInAddress("nas/", nfs = true))
    }

    @Test fun validatesNamesWithoutDecodingOrRewritingThem() {
        for (name in listOf("", ".", "..", "x/y", "x\\y", "x\u0000y", "x\ry", "x\ny")) {
            assertFalse(name, validDocumentName(name))
        }
        for (name in listOf(".hidden", "...", "100% + café", "%2F", "文".repeat(4096))) {
            assertTrue(name, validDocumentName(name))
            assertEquals(name, documentPath("id/$name/"))
        }
        assertEquals("", documentPath("id"))
        assertFalse(isDocumentDescendant("id", "id/"))
        assertNull(documentPath("id//file"))
    }
}
