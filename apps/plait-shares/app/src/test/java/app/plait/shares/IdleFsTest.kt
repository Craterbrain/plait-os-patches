package app.plait.shares

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.IOException

class IdleFsTest {
    private class File : RemoteFile {
        var closes = 0
            private set

        override val size = 0L

        override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int) = 0
        override fun write(offset: Long, src: ByteArray, srcOffset: Int, length: Int) = Unit
        override fun flush() = Unit
        override fun close() { closes++ }
    }

    private class Fs : RemoteFs, Closeable {
        var closes = 0
            private set
        val file = File()

        override fun stat(path: String) = RemoteEntry(path, false, 0, null)
        override fun list(path: String) = emptyList<RemoteEntry>()
        override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile {
            if (path.isEmpty()) throw IOException("open failed")
            return file
        }

        override fun exists(path: String) = true
        override fun mkdir(path: String) = Unit
        override fun createFile(path: String) = Unit
        override fun delete(path: String) = Unit
        override fun rename(from: String, to: String) = Unit
        override fun describe(e: Throwable) = e.toString()
        override fun close() { closes++ }
    }

    private val share = Share("id", Server("nas"), "Media")

    @Test fun openFileKeepsConnectionAliveUntilIdleDeadlineAfterClose() {
        var now = 0L
        val connections = mutableListOf<Fs>()
        val fs = IdleFs(share, clock = { now }) { Fs().also { connections += it } }
        val file = fs.open("file", write = false, truncate = false)
        val first = connections.single()
        now = Remotes.IDLE_MS * 2
        assertEquals(0L, fs.idleSince(now))
        assertFalse(fs.closeIfIdle(now))

        file.close()
        val deadline = now + Remotes.IDLE_MS
        now++
        file.close()
        assertEquals(1, first.file.closes)
        assertEquals(1L, fs.idleSince(now))
        assertFalse(fs.closeIfIdle(deadline - 1))
        assertTrue(fs.closeIfIdle(deadline))
        assertEquals(1, first.closes)

        assertEquals("file", fs.stat("file").name)
        assertEquals(2, connections.size)
    }

    @Test fun failedOpenReleasesConnectionForIdleEviction() {
        var now = 0L
        val inner = Fs()
        val fs = IdleFs(share, clock = { now }) { inner }
        now = 20
        assertThrows(IOException::class.java) { fs.open("", write = false, truncate = false) }
        assertFalse(fs.closeIfIdle(now + Remotes.IDLE_MS - 1))
        assertTrue(fs.closeIfIdle(now + Remotes.IDLE_MS))
        assertEquals(1, inner.closes)
    }
}
