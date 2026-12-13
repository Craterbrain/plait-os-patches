package app.plait.shares.nfs

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/** XDR (RFC 4506): big-endian 32-bit units, opaque data padded to 4 bytes. */
class XdrWriter {
    private val out = ByteArrayOutputStream()
    fun int(v: Int) = apply { out.write(v ushr 24); out.write(v ushr 16); out.write(v ushr 8); out.write(v) }
    fun long(v: Long) = apply { int((v ushr 32).toInt()); int(v.toInt()) }
    fun bool(v: Boolean) = int(if (v) 1 else 0)
    fun fixed(bytes: ByteArray) = apply { out.write(bytes); repeat((4 - bytes.size % 4) % 4) { out.write(0) } }
    fun opaque(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) = apply {
        int(length); out.write(bytes, offset, length); repeat((4 - length % 4) % 4) { out.write(0) }
    }
    fun string(s: String) = opaque(s.toByteArray(Charsets.UTF_8))
    fun bytes(): ByteArray = out.toByteArray()
}

class XdrReader(private val buf: ByteBuffer) {
    fun int(): Int = buf.int
    fun uint(): Long = buf.int.toLong() and 0xffffffffL
    fun long(): Long = buf.long
    fun bool() = buf.int != 0
    fun fixed(n: Int): ByteArray {
        checkOpaqueLength(n)
        return ByteArray(n).also { buf.get(it); skip(n) }
    }
    fun opaque(): ByteArray = fixed(buf.int)
    fun string(): String = String(opaque(), Charsets.UTF_8)
    /** Reads opaque data straight into [dest]; returns its length. */
    fun opaqueInto(dest: ByteArray, offset: Int, limit: Int): Int {
        val n = buf.int
        checkOpaqueLength(n)
        if (n > limit || offset !in 0..dest.size || n > dest.size - offset) throw RpcException("invalid opaque length")
        buf.get(dest, offset, n); skip(n)
        return n
    }
    private fun checkOpaqueLength(n: Int) {
        if (n < 0 || n > buf.remaining() || (4 - n % 4) % 4 > buf.remaining() - n) {
            throw RpcException("invalid opaque length")
        }
    }

    private fun skip(n: Int) { val pad = (4 - n % 4) % 4; buf.position(buf.position() + pad) }
}

/** AUTH_SYS (AUTH_UNIX): who the calls are made as. NFSv3 servers trust these numbers, hence reserved ports. */
data class AuthSys(val uid: Int, val gid: Int, val gids: List<Int> = listOf(gid), val machine: String = "plaitos")

class RpcException(message: String) : IOException(message)

/**
 * ONC RPC (RFC 5531) over one TCP stream with record marking. Calls are made one at a time (synchronized); a broken
 * stream makes the connection unusable ([closed]), and the caller opens a new one.
 */
class RpcConnection(private val input: InputStream, private val output: OutputStream, private val resource: Closeable) : Closeable {
    private val data = DataInputStream(input.buffered(64 * 1024))
    private val xids = AtomicInteger((System.nanoTime() and 0x7fffffff).toInt())
    @Volatile var closed = false
        private set

    @Synchronized
    fun call(program: Int, version: Int, procedure: Int, auth: AuthSys?, args: XdrWriter.() -> Unit = {}): XdrReader {
        if (closed) throw IOException("connection closed")
        val xid = xids.incrementAndGet()
        val w = XdrWriter().int(xid).int(0 /* CALL */).int(2 /* RPC version */).int(program).int(version).int(procedure)
        if (auth == null) {
            w.int(0).int(0)
        } else {
            val cred = XdrWriter().int((System.currentTimeMillis() / 1000).toInt()).string(auth.machine)
                .int(auth.uid).int(auth.gid).int(auth.gids.size).also { c -> auth.gids.forEach { c.int(it) } }.bytes()
            w.int(1 /* AUTH_SYS */).opaque(cred)
        }
        w.int(0).int(0)   // verifier: none
        w.args()
        val body = w.bytes()
        try {
            val header = 0x80000000.toInt() or body.size
            output.write(byteArrayOf((header ushr 24).toByte(), (header ushr 16).toByte(), (header ushr 8).toByte(), header.toByte()))
            output.write(body)
            output.flush()
            while (true) {
                val reply = XdrReader(ByteBuffer.wrap(readRecord()))
                if (reply.int() != xid) continue   // a late reply to an abandoned call
                if (reply.int() != 1) throw RpcException("not a reply")
                if (reply.int() != 0) {
                    // MSG_DENIED: RPC_MISMATCH (0) or AUTH_ERROR (1, with why)
                    val kind = reply.int()
                    throw RpcException(if (kind == 1) "the server refused the sign-in (auth error ${reply.int()})" else "RPC version mismatch")
                }
                reply.int(); reply.opaque()   // verifier
                when (val stat = reply.int()) {
                    0 -> return reply
                    1 -> throw RpcException("the server doesn't offer this service")
                    2 -> throw RpcException("the server doesn't offer this version")
                    3 -> throw RpcException("the server doesn't know this call")
                    4 -> throw RpcException("the server couldn't read the call")
                    else -> throw RpcException("RPC error $stat")
                }
            }
        } catch (e: RpcException) {
            throw e
        } catch (e: BufferUnderflowException) {
            close()
            throw IOException(e.message, e)
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    private fun readRecord(): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val header = try { data.readInt() } catch (e: EOFException) { throw IOException("the server closed the connection") }
            val length = header and 0x7fffffff
            if (length > 64 * 1024 * 1024 - out.size()) throw IOException("reply too large")
            val chunk = ByteArray(length)
            data.readFully(chunk)
            out.write(chunk)
            if (header and 0x80000000.toInt() != 0) return out.toByteArray()
        }
    }

    override fun close() {
        closed = true
        runCatching { resource.close() }
    }
}

/** Opens TCP connections to an NFS server; from a reserved port when [reserved] and the phone allows it. */
fun interface Connector {
    fun open(host: String, port: Int, reserved: Boolean): RpcConnection
}

/** A plain connection (from an unprivileged port): what servers accept with the export's "insecure" option. */
val plainConnector = Connector { host, port, _ ->
    val socket = java.net.Socket()
    try {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.connect(java.net.InetSocketAddress(host, port), 10_000)
        socket.soTimeout = 60_000
        RpcConnection(socket.getInputStream(), socket.getOutputStream(), socket)
    } catch (e: Exception) {
        runCatching { socket.close() }
        throw e
    }
}
