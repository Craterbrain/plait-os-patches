package app.plait.shares

import app.plait.shares.nfs.AuthSys
import app.plait.shares.nfs.RpcConnection
import app.plait.shares.nfs.XdrReader
import app.plait.shares.nfs.XdrWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer

class RpcTest {
    @Test fun encodesAuthSysAndJoinsReplyFragmentsAfterIgnoringStaleReply() {
        val input = object : ByteArrayInputStream(byteArrayOf()) {
            fun reply(xid: Int) {
                val body = XdrWriter().int(xid).int(1).int(0).int(0).opaque(byteArrayOf())
                    .int(0).long(Long.MAX_VALUE).bytes()
                buf = XdrWriter().int(Int.MIN_VALUE or 4).int(xid - 1).int(4).int(xid)
                    .int(Int.MIN_VALUE or (body.size - 4)).fixed(body.copyOfRange(4, body.size)).bytes()
                pos = 0
                count = buf.size
            }
        }
        val output = object : ByteArrayOutputStream() {
            override fun flush() {
                val bytes = toByteArray()
                val call = XdrReader(ByteBuffer.wrap(bytes))
                assertEquals(Int.MIN_VALUE or (bytes.size - 4), call.int())
                val xid = call.int()
                assertEquals(listOf(0, 2, 100003, 3, 6, 1), List(6) { call.int() })
                val credentialBytes = ByteBuffer.wrap(call.opaque())
                val credential = XdrReader(credentialBytes)
                credential.int() // Timestamp
                assertEquals("client", credential.string())
                assertEquals(listOf(0, 100, 2, 100, 200), List(5) { credential.int() })
                assertFalse(credentialBytes.hasRemaining())
                assertEquals(listOf(0, 0, 42), List(3) { call.int() })
                input.reply(xid)
            }
        }

        RpcConnection(input, output) {}.use { connection ->
            val auth = AuthSys(0, 100, listOf(100, 200), "client")
            assertEquals(Long.MAX_VALUE, connection.call(100003, 3, 6, auth) { int(42) }.long())
        }
    }

    @Test fun incompleteReplyHeaderClosesConnectionAndReportsIoFailure() {
        val emptyRecord = XdrWriter().int(Int.MIN_VALUE).bytes()
        assertBrokenConnection(emptyRecord)
    }

    @Test fun oversizedRecordAndTruncatedFragmentCloseConnection() {
        assertBrokenConnection(XdrWriter().int(Int.MIN_VALUE or (64 * 1024 * 1024 + 1)).bytes())
        assertBrokenConnection(XdrWriter().int(Int.MIN_VALUE or 8).int(0).bytes())
    }

    private fun assertBrokenConnection(reply: ByteArray) {
        var closes = 0
        val connection = RpcConnection(ByteArrayInputStream(reply), ByteArrayOutputStream()) { closes++ }
        assertThrows(IOException::class.java) { connection.call(100003, 3, 0, null) }
        assertTrue(connection.closed)
        assertEquals(1, closes)
        assertThrows(IOException::class.java) { connection.call(100003, 3, 0, null) }
        assertEquals(1, closes)
    }
}
