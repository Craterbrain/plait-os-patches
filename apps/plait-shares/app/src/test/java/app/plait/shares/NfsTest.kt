package app.plait.shares

import app.plait.shares.nfs.AuthSys
import app.plait.shares.nfs.Mount
import app.plait.shares.nfs.Nfs3Session
import app.plait.shares.nfs.NfsException
import app.plait.shares.nfs.plainConnector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.Socket

/**
 * Against a real NFSv3 server: unfs3 on this computer (no root: `unfsd -u -p -t -s -n 20490 -m 20491`, export with
 * "insecure"; see the README). NFS_TEST_EXPORT is the exported folder. Skipped when nothing listens.
 */
class NfsTest {
    private val host = System.getenv("NFS_TEST_HOST") ?: "127.0.0.1"
    private val export = System.getenv("NFS_TEST_EXPORT") ?: ""
    private val auth = AuthSys(System.getenv("NFS_TEST_UID")?.toInt() ?: 1000, System.getenv("NFS_TEST_GID")?.toInt() ?: 1000)
    private fun up() = export.isNotEmpty() && runCatching { Socket(host, 20490).close() }.isSuccess
    private fun session() = Nfs3Session(host, export, auth, plainConnector, nfsPort = 20490, mountPort = 20491)

    @Test fun listsExports() {
        assumeTrue(up())
        val exports = Mount.exports(host, plainConnector, 20491)
        assertTrue(exports.toString(), exports.any { it.path == export })
    }

    @Test fun listsAndReads() {
        assumeTrue(up())
        session().use { s ->
            val names = s.list("").map { it.name }
            assertTrue(names.toString(), "hello.txt" in names && "Photos" in names)
            assertTrue(s.list("").first { it.name == "Photos" }.attr!!.isDir)
            val buf = ByteArray(100)
            val n = s.read("hello.txt", 0, buf, 0, 100)
            assertEquals("hello over nfs\n", String(buf, 0, n))
        }
    }

    @Test fun writesRenamesAndDeletes() {
        assumeTrue(up())
        session().use { s ->
            if (s.exists("plait-test")) s.delete("plait-test")
            s.mkdir("plait-test")
            s.create("plait-test/a.txt")
            val big = ByteArray(700_000) { (it % 251).toByte() }   // several WRITE calls
            s.write("plait-test/a.txt", 0, big, 0, big.size)
            s.commit("plait-test/a.txt")
            assertEquals(big.size.toLong(), s.getattr("plait-test/a.txt").size)
            s.rename("plait-test/a.txt", "plait-test/b.txt")
            assertFalse(s.exists("plait-test/a.txt"))
            val back = ByteArray(big.size)
            var done = 0
            while (done < back.size) { val n = s.read("plait-test/b.txt", done.toLong(), back, done, back.size - done); if (n <= 0) break; done += n }
            assertTrue(big.contentEquals(back))
            s.truncate("plait-test/b.txt", 10)
            assertEquals(10L, s.getattr("plait-test/b.txt").size)
            val dup = runCatching { s.create("plait-test/b.txt") }.exceptionOrNull()
            assertEquals(NfsException.EXIST, (dup as NfsException).status)
            s.delete("plait-test")
            assertFalse(s.exists("plait-test"))
        }
    }

    @Test fun reconnects() {
        assumeTrue(up())
        session().use { s ->
            s.list("")
            s.close()   // as if the connection dropped
            assertTrue(s.list("").isNotEmpty())
        }
    }

    /** The path the Files provider takes: RemoteFs for an NFS share (the Broker isn't there on a computer: plain). */
    @Test fun remoteFsForAnNfsShare() {
        assumeTrue(up())
        val share = Share("n", Server(host, 20490, Login(uid = auth.uid, gid = auth.gid), Protocol.NFS, mountPort = 20491), export, "Test")
        val fs = Remotes.of(share)
        if (fs.exists("plait-fs")) fs.delete("plait-fs")
        fs.mkdir("plait-fs")
        fs.open("plait-fs/note.txt", write = true, truncate = true).use { f ->
            val bytes = "from the provider".toByteArray()
            f.write(0, bytes, 0, bytes.size)
            f.flush()
        }
        val entry = fs.list("plait-fs").single()
        assertEquals("note.txt", entry.name)
        assertEquals(17L, entry.size)
        val buf = ByteArray(64)
        val n = fs.open("plait-fs/note.txt", write = false, truncate = false).use { it.read(0, buf, 0, buf.size) }
        assertEquals("from the provider", String(buf, 0, n))
        fs.rename("plait-fs/note.txt", "plait-fs/renamed.txt")
        assertTrue(fs.exists("plait-fs/renamed.txt"))
        fs.delete("plait-fs")
        assertFalse(fs.exists("plait-fs"))
        assertTrue(fs.stat("").dir)
    }
}
