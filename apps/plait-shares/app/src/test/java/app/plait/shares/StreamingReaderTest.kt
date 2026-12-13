package app.plait.shares

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class StreamingReaderTest {
    private class Transfer(override val input: InputStream) : StreamingReader.Transfer {
        var closes = 0
            private set

        override fun close() { closes++ }
    }

    @Test fun sequentialReadsReuseTransferAndSeekReopensIt() {
        val offsets = mutableListOf<Long>()
        val transfers = mutableListOf<Transfer>()
        val source = byteArrayOf(1, 2, 3, 4)
        val dest = ByteArray(6)
        StreamingReader { offset ->
            offsets += offset
            val input = object : ByteArrayInputStream(source.copyOfRange(offset.toInt(), source.size)) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(1, len))
            }
            Transfer(input).also { transfers += it }
        }.use { reader ->
            assertEquals(2, reader.read(0, dest, 1, 2))
            assertEquals(2, reader.read(2, dest, 3, 3))
            assertEquals(0, reader.read(4, dest, 5, 1))
            assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4, 0), dest)
            assertEquals(listOf(0L), offsets)

            assertEquals(1, reader.read(1, dest, 0, 1))
            assertEquals(2.toByte(), dest[0])
            assertEquals(listOf(0L, 1L), offsets)
            assertEquals(1, transfers.first().closes)
        }
        assertEquals(listOf(1, 1), transfers.map { it.closes })
    }

    @Test fun readFailureClosesTransferAndCanRetryAtLargeOffset() {
        val failure = IOException("read failed")
        val broken = Transfer(object : InputStream() {
            override fun read(): Int = throw failure
        })
        val working = Transfer(ByteArrayInputStream(byteArrayOf(42)))
        val offsets = mutableListOf<Long>()
        val offset = Long.MAX_VALUE - 1
        val dest = ByteArray(1)
        StreamingReader {
            offsets += it
            if (offsets.size == 1) broken else working
        }.use { reader ->
            assertSame(failure, assertThrows(IOException::class.java) { reader.read(offset, dest, 0, 1) })
            assertEquals(1, broken.closes)
            assertEquals(1, reader.read(offset, dest, 0, 1))
            assertArrayEquals(byteArrayOf(42), dest)
        }
        assertEquals(listOf(offset, offset), offsets)
        assertEquals(1, working.closes)
    }
}
