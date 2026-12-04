package app.plait.shares

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.Socket

/**
 * Connections close after Remotes.IDLE_MS unused, never while a file is open, and come back on the next call.
 * Uses the rclone SFTP test server (see ProtocolsTest) and counts the server's open connections.
 */
class IdleTest {
    private val pass = System.getenv("DAV_TEST_PASS").orEmpty()
    private fun up() = pass.isNotEmpty() && runCatching { Socket("127.0.0.1", 2022).close() }.isSuccess

    /** Established TCP connections from this process to port 2022 (Linux /proc/net/tcp*). */
    private fun connections(): Int = listOf("/proc/net/tcp", "/proc/net/tcp6").sumOf { f ->
        java.io.File(f).readLines().drop(1).count { line ->
            val cols = line.trim().split(Regex("\\s+"))
            cols.size > 3 && cols[2].endsWith(":07E6") && cols[3] == "01"   // remote port 2022, ESTABLISHED
        }
    }

    @Test fun closesWhenUnusedAndNotWhileAFileIsOpen() {
        assumeTrue(up())
        val share = Share("idle", Server("127.0.0.1", 2022, Login("plait", pass), Protocol.SFTP), "/", "Idle")
        val before = connections()
        val fs = Remotes.of(share)
        fs.list("")
        assertEquals(before + 1, connections())

        // A file open for longer than the idle time keeps the connection
        val file = fs.open("hello.txt", write = false, truncate = false)
        Remotes.sweep(monotonicMs() + Remotes.IDLE_MS * 2)
        val buf = ByteArray(8)
        assertTrue(file.read(0, buf, 0, 8) > 0)
        assertEquals(before + 1, connections())
        file.close()

        // Unused for the idle time: closed
        Remotes.sweep(monotonicMs() + Remotes.IDLE_MS + 1)
        Thread.sleep(300)
        assertEquals(before, connections())

        // The next call connects again
        assertTrue(fs.list("").isNotEmpty())
        assertEquals(before + 1, connections())
        Remotes.forget()
    }
}
