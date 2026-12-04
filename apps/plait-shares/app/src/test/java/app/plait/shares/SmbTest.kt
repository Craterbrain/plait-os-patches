package app.plait.shares

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.util.EnumSet

/**
 * Against a real server: a Samba on this computer (share "Test" on port 4450; see the README's test notes).
 * Skipped when nothing listens there.
 */
class SmbTest {
    private val host = System.getenv("SMB_TEST_HOST") ?: "127.0.0.1"
    private val port = (System.getenv("SMB_TEST_PORT") ?: "4450").toInt()
    private val server = Server(host, port)
    /** Writing needs an account on a Samba not run as root (its guest is read-only): SMB_TEST_USER / SMB_TEST_PASS. */
    private val account = System.getenv("SMB_TEST_USER")?.let { Server(host, port, Login(it, System.getenv("SMB_TEST_PASS").orEmpty())) }

    private fun up() = runCatching { Socket(host, port).close() }.isSuccess

    @Test fun parsesAddresses() {
        assertEquals("nas.local" to 0, Server.parseAddress("nas.local"))
        assertEquals("192.168.1.2" to 4450, Server.parseAddress("192.168.1.2:4450"))
        assertEquals("pc" to 0, Server.parseAddress("\\\\pc\\Share"))
        assertEquals("nas" to 0, Server.parseAddress("smb://nas/Media/x"))
        assertEquals("fe80::1" to 445, Server.parseAddress("[fe80::1]:445"))
    }

    @Test fun listsShares() {
        assumeTrue(up())
        val shares = Smb.listShares(server)
        assertTrue(shares.toString(), shares.any { it.name == "Test" })
        assertTrue("no hidden \$ shares", shares.none { it.name.endsWith("$") })
    }

    @Test fun readsWritesAndRenames() {
        assumeTrue(up() && account != null)
        val share = Share("t", account!!, "Test")
        Smb.onShare(share) { disk ->
            val names = disk.list("").map { it.fileName }
            assertTrue(names.toString(), "hello.txt" in names)
            disk.openFile("plait-test.txt", EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF, null).use { it.write("written by the test".toByteArray(), 0) }
            disk.open("plait-test.txt", EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, null).use { it.rename("plait-test-renamed.txt", false) }
            val buf = ByteArray(64)
            val n = disk.openFile("plait-test-renamed.txt", EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, null).use { it.read(buf, 0) }
            assertEquals("written by the test", String(buf, 0, n))
            disk.rm("plait-test-renamed.txt")
        }
    }

    @Test fun reconnectsAfterTheConnectionGoes() {
        assumeTrue(up())
        val share = Share("t", server, "Test")
        Smb.onShare(share) { it.list("") }
        Smb.session(server).connection.close(true)
        assertTrue(Smb.onShare(share) { it.list("") }.isNotEmpty())
    }

    @Test fun saysWhyAWrongShareFails() {
        assumeTrue(up())
        val e = runCatching { Smb.tryShare(server, "Nope") }.exceptionOrNull()!!
        assertEquals("There's no share by that name.", Smb.describe(e, server))
    }
}
