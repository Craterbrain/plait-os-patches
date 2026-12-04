package app.plait.shares

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.net.Socket

/**
 * SFTP, FTP and WebDAV against rclone on this computer (one folder served three ways, see the README):
 * `rclone serve sftp|ftp|webdav DIR --user plait --pass $PASS` on 2022, 2121 and 8088. DAV_TEST_PASS is the password.
 */
@RunWith(Parameterized::class)
class ProtocolsTest(private val protocol: Protocol, private val port: Int) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun servers() = listOf(arrayOf<Any>(Protocol.SFTP, 2022), arrayOf<Any>(Protocol.FTP, 2121), arrayOf<Any>(Protocol.WEBDAV, 8088))
    }

    private val pass = System.getenv("DAV_TEST_PASS").orEmpty()
    private fun up() = pass.isNotEmpty() && runCatching { Socket("127.0.0.1", port).close() }.isSuccess
    private val server = Server("127.0.0.1", port, Login("plait", pass), protocol, tls = false)
    private fun fs() = Remotes.of(Share("t-$protocol", server, "/", "Test"))

    @Test fun listsAndReads() {
        assumeTrue(up())
        val fs = fs()
        val names = fs.list("").associateBy { it.name }
        assertTrue(names.keys.toString(), "hello.txt" in names && "Photos" in names)
        assertTrue(names.getValue("Photos").dir)
        assertEquals(23L, names.getValue("hello.txt").size)
        val buf = ByteArray(64)
        val n = fs.open("hello.txt", write = false, truncate = false).use { f -> f.read(0, buf, 0, 64) }
        assertEquals("hello over the network\n", String(buf, 0, n))
        // A read that jumps (Files seeks): from offset 6
        val m = fs.open("hello.txt", write = false, truncate = false).use { f -> f.read(6, buf, 0, 64) }
        assertEquals("over the network\n", String(buf, 0, m))
    }

    @Test fun writesRenamesAndDeletes() {
        assumeTrue(up())
        val fs = fs()
        val dir = "plait-$protocol"
        if (fs.exists(dir)) fs.delete(dir)
        fs.mkdir(dir)
        val big = ByteArray(300_000) { (it % 251).toByte() }
        fs.open("$dir/a.bin", write = true, truncate = true).use { f ->
            f.write(0, big, 0, 100_000)
            f.write(100_000, big, 100_000, 200_000)
        }
        assertEquals(big.size.toLong(), fs.stat("$dir/a.bin").size)
        fs.rename("$dir/a.bin", "$dir/b.bin")
        assertFalse(fs.exists("$dir/a.bin"))
        val back = ByteArray(big.size)
        fs.open("$dir/b.bin", write = false, truncate = false).use { f ->
            var done = 0
            while (done < back.size) { val n = f.read(done.toLong(), back, done, back.size - done); if (n <= 0) break; done += n }
        }
        assertTrue(big.contentEquals(back))
        fs.createFile("$dir/empty.txt")
        assertEquals(0L, fs.stat("$dir/empty.txt").size)
        fs.mkdir("$dir/sub")
        fs.createFile("$dir/sub/x.txt")
        fs.delete(dir)
        assertFalse(fs.exists(dir))
    }

    @Test fun saysWhenThePasswordIsWrong() {
        assumeTrue(up())
        val bad = Share("bad-$protocol", server.copy(login = Login("plait", "wrong")), "/", "Test")
        val fs = Remotes.of(bad)
        val e = runCatching { fs.list("") }.exceptionOrNull()!!
        assertEquals("The user name or password is wrong.", fs.describe(e))
    }

    /** Read-write without truncating (an editor saving in place): the rest of the file stays. */
    @Test fun editsInPlace() {
        assumeTrue(up())
        // rclone's SFTP server fails reads on a handle opened read-write; OpenSSH does them (checked by hand with the
        // same sshj calls against a user-mode sshd, 2026-11-29)
        assumeTrue(protocol != Protocol.SFTP)
        val fs = fs()
        val name = "edit-$protocol.txt"
        fs.open(name, write = true, truncate = true).use { f -> "0123456789".toByteArray().let { f.write(0, it, 0, it.size) } }
        fs.open(name, write = true, truncate = false).use { f ->
            val buf = ByteArray(10)
            assertEquals(10, f.read(0, buf, 0, 10))
            "AB".toByteArray().let { f.write(4, it, 0, it.size) }
        }
        val back = ByteArray(32)
        val n = fs.open(name, write = false, truncate = false).use { it.read(0, back, 0, 32) }
        assertEquals("0123AB6789", String(back, 0, n))
        fs.delete(name)
    }
}
