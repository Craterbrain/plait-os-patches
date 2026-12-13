package app.plait.scan

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One packet as it was recorded: [length] bytes on the wire, of which [data] was kept. */
class RawPacket(val micros: Long, val length: Int, val data: ByteArray, val link: Int)

/** Reads packet captures one packet at a time: pcap (what the capture helper sends and Scan saves) and pcapng (Wireshark's own). */
class PcapReader(input: InputStream) {
    private val stream = BufferedInputStream(input, 64 * 1024)
    private var big = false
    private var nano = false
    private var ng = false
    private var link = 0

    private class Interface(val link: Int, val snapLength: Long, val unitsPerSecond: Long)
    private val interfaces = ArrayList<Interface>()

    init {
        val m = read(4) ?: throw EOFException("nothing was captured")
        when (m.joinToString("") { "%02x".format(it) }) {
            "d4c3b2a1" -> Unit
            "4d3cb2a1" -> nano = true
            "a1b2c3d4" -> big = true
            "a1b23c4d" -> { big = true; nano = true }
            "0a0d0d0a" -> ng = true
            // "error: ...", the capture helper's way of saying why not
            "6572726f" -> throw IOException(("erro" + String(stream.readUpTo(200))).removePrefix("error: ").trim())
            else -> throw IOException("not a packet capture (pcap or pcapng)")
        }
        if (ng) {
            section()
        } else {
            val h = read(20) ?: throw EOFException("the file ends in its header")
            link = int(h, 16) and 0xffff
        }
    }

    /** The next packet, or null at the end (also when the last one is cut off, as a capture that was killed leaves it). */
    fun next(): RawPacket? = if (ng) nextBlock() else {
        val h = read(16)
        if (h == null) null else {
            val data = read(size(int(h, 8)))
            val seconds = int(h, 0).toLong() and 0xffffffffL
            val part = int(h, 4).toLong() and 0xffffffffL
            if (data == null) null else RawPacket(seconds * 1_000_000 + if (nano) part / 1000 else part, int(h, 12), data, link)
        }
    }

    private fun section() {
        val length = read(4) ?: throw EOFException()
        val order = read(4) ?: throw EOFException()
        big = order[0] == 0x1a.toByte()
        interfaces.clear()
        read(size(int(length, 0) - 12)) ?: throw EOFException()
    }

    private fun nextBlock(): RawPacket? {
        while (true) {
            val type = read(4) ?: return null
            if (int(type, 0) == 0x0a0d0d0a) { section(); continue }
            val length = int(read(4) ?: return null, 0)
            val body = read(size(length - 12)) ?: return null
            read(4) ?: return null
            when (int(type, 0)) {
                1 -> interfaces += Interface(short(body, 0), int(body, 4).toLong() and 0xffffffffL, resolution(body))
                6 -> {
                    if (body.size < 20) throw IOException("the file is damaged")
                    val from = interfaces.getOrNull(int(body, 0)) ?: throw IOException("the file is damaged")
                    val ticks = (int(body, 4).toLong() shl 32) or (int(body, 8).toLong() and 0xffffffffL)
                    val stored = int(body, 12)
                    if (stored < 0 || stored > body.size - 20) throw IOException("the file is damaged")
                    val per = from.unitsPerSecond
                    return RawPacket(ticks / per * 1_000_000 + (ticks % per * 1e6 / per).toLong(), int(body, 16), body.copyOfRange(20, 20 + stored), from.link)
                }
                3 -> {
                    val from = interfaces.firstOrNull() ?: throw IOException("the file is damaged")
                    val whole = int(body, 0)
                    val stored = size(if (from.snapLength == 0L) whole else minOf(whole.toLong(), from.snapLength).toInt())
                    if (stored > body.size - 4) throw IOException("the file is damaged")
                    return RawPacket(0, whole, body.copyOfRange(4, 4 + stored), from.link)
                }
            }
        }
    }

    /** An interface's clock, from its if_tsresol option; microseconds when it does not say. */
    private fun resolution(body: ByteArray): Long {
        var p = 8
        while (p + 4 <= body.size) {
            val code = short(body, p)
            val n = short(body, p + 2)
            if (code == 0) break
            if (code == 9 && n >= 1 && p + 4 < body.size) {
                val v = body[p + 4].toInt()
                val e = v and 0x7f
                return if (v and 0x80 != 0) 1L shl e.coerceAtMost(40) else generateSequence(1L) { it * 10 }.elementAt(e.coerceAtMost(12))
            }
            p += 4 + (n + 3) / 4 * 4
        }
        return 1_000_000
    }

    private fun size(n: Int): Int = if (n in 0..MAX_PACKET) n else throw IOException("the file is damaged")

    private fun read(n: Int): ByteArray? = stream.readUpTo(n).takeIf { it.size == n }

    private fun short(b: ByteArray, o: Int): Int {
        if (o + 2 > b.size) throw IOException("the file is damaged")
        val x = b[o].toInt() and 0xff
        val y = b[o + 1].toInt() and 0xff
        return if (big) x shl 8 or y else y shl 8 or x
    }

    private fun int(b: ByteArray, o: Int): Int {
        if (o + 4 > b.size) throw IOException("the file is damaged")
        val v = (0 until 4).fold(0) { a, i -> a shl 8 or (b[o + i].toInt() and 0xff) }
        return if (big) v else Integer.reverseBytes(v)
    }

    private companion object {
        const val MAX_PACKET = 16 * 1024 * 1024
    }
}

/** Writes a pcap file any tool opens. [packet] returns where in the file the packet's bytes start. */
class PcapWriter(private val out: OutputStream, link: Int) {
    private var at = 0L

    init {
        ints(0xa1b2c3d4.toInt(), 0x00040002, 0, 0, 262_144, link)
    }

    fun packet(p: RawPacket): Long {
        ints((p.micros / 1_000_000).toInt(), (p.micros % 1_000_000).toInt(), p.data.size, p.length)
        val start = at
        out.write(p.data)
        at += p.data.size
        return start
    }

    private fun ints(vararg values: Int) {
        val b = java.nio.ByteBuffer.allocate(values.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        values.forEach { b.putInt(it) }
        out.write(b.array())
        at += b.capacity()
    }
}
