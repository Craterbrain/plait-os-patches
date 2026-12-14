package app.plait.shares

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WholeFileUploadTest {

    @Test fun truncatedReadWriteHandleDoesNotReadOldBytes() {
        withFile(truncate = true) { file ->
            val buffer = ByteArray(3)
            assertEquals(0L, file.size)
            assertEquals(0, file.read(0, buffer, 0, buffer.size))
            file.write(0, byteArrayOf(7, 8), 0, 2)
            assertEquals(2L, file.size)
            assertEquals(2, file.read(0, buffer, 0, buffer.size))
            assertArrayEquals(byteArrayOf(7, 8), buffer.copyOf(2))
        }
    }

    @Test fun nonTruncatedHandleStreamsRemoteBytesBeforeAWrite() {
        withFile(truncate = false) { file ->
            val buffer = ByteArray(3)
            assertEquals(3, file.read(0, buffer, 0, buffer.size))
            assertArrayEquals(byteArrayOf(1, 2, 3), buffer)
        }
    }

    private fun withFile(truncate: Boolean, use: (RemoteFile) -> Unit) {
        val remote = byteArrayOf(1, 2, 3)
        val reader = StreamingReader { offset ->
            object : StreamingReader.Transfer {
                override val input = ByteArrayInputStream(remote, offset.toInt(), remote.size - offset.toInt())
                override fun close() = input.close()
            }
        }
        WholeFileUpload(3L, truncate, reader, download = { it.writeBytes(remote) }, upload = {}).use(use)
    }
}
