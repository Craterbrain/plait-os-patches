package app.plait.shares

import app.plait.shares.nfs.RpcException
import app.plait.shares.nfs.XdrReader
import app.plait.shares.nfs.XdrWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class XdrTest {
    @Test fun numericExtremesAndBooleansRoundTrip() {
        val buffer = ByteBuffer.wrap(XdrWriter().int(Int.MIN_VALUE).int(Int.MAX_VALUE).int(-1)
            .long(Long.MIN_VALUE).long(Long.MAX_VALUE).bool(false).bool(true).bytes())
        val reader = XdrReader(buffer)
        assertEquals(Int.MIN_VALUE, reader.int())
        assertEquals(Int.MAX_VALUE, reader.int())
        assertEquals(0xffff_ffffL, reader.uint())
        assertEquals(Long.MIN_VALUE, reader.long())
        assertEquals(Long.MAX_VALUE, reader.long())
        assertFalse(reader.bool())
        assertTrue(reader.bool())
        assertFalse(buffer.hasRemaining())
    }

    @Test fun opaqueSliceWritesBigEndianLengthAndZeroPadding() {
        val bytes = XdrWriter().opaque(byteArrayOf(9, 1, 2, 3, 9), offset = 1, length = 3)
            .int(0x01020304).bytes()
        assertArrayEquals(byteArrayOf(0, 0, 0, 3, 1, 2, 3, 0, 1, 2, 3, 4), bytes)
        val reader = XdrReader(ByteBuffer.wrap(bytes))
        val dest = ByteArray(5) { 9 }
        assertEquals(3, reader.opaqueInto(dest, 1, 3))
        assertArrayEquals(byteArrayOf(9, 1, 2, 3, 9), dest)
        assertEquals(0x01020304, reader.int())
    }

    @Test fun stringsRoundTripAcrossEveryPaddingLength() {
        val strings = listOf("", "a", "é", "文", "📁", "é".repeat(40_000))
        val writer = XdrWriter()
        strings.forEach { writer.string(it) }
        val buffer = ByteBuffer.wrap(writer.bytes())
        val reader = XdrReader(buffer)
        assertEquals(strings, strings.map { reader.string() })
        assertFalse(buffer.hasRemaining())
    }

    @Test fun rejectsNegativeLengthsAndMissingPaddingBeforeCopying() {
        val negative = XdrWriter().int(-1).bytes()
        val missingPadding = byteArrayOf(0, 0, 0, 1, 42)
        for (bytes in listOf(negative, missingPadding)) {
            val reader = XdrReader(ByteBuffer.wrap(bytes))
            val dest = byteArrayOf(9)
            assertThrows(RpcException::class.java) { reader.opaqueInto(dest, 0, 1) }
            assertArrayEquals(byteArrayOf(9), dest)
        }
    }

    @Test fun destinationEndOnlyAcceptsEmptyValues() {
        val bytes = XdrWriter().opaque(byteArrayOf()).opaque(byteArrayOf(1)).bytes()
        val reader = XdrReader(ByteBuffer.wrap(bytes))
        val dest = byteArrayOf(9)
        assertEquals(0, reader.opaqueInto(dest, dest.size, 0))
        assertThrows(RpcException::class.java) { reader.opaqueInto(dest, dest.size, Int.MAX_VALUE) }
        assertArrayEquals(byteArrayOf(9), dest)
    }
}
