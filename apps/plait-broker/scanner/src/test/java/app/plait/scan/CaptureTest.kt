package app.plait.scan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random

class CaptureTest {
    @get:Rule val folder = TemporaryFolder()

    private fun hex(s: String) = s.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun str(s: String) = s.toByteArray().joinToString("") { "%02x".format(it) }
    private fun be16(n: Int) = "%04x".format(n)

    private fun ip(protocol: Int, body: String, src: String = "c0a80105", dst: String = "c0a80101") =
        hex("4500" + be16(20 + body.length / 2) + "00004000" + "40" + "%02x".format(protocol) + "0000" + src + dst + body)
    private fun udp(from: Int, to: Int, body: String) = be16(from) + be16(to) + be16(8 + body.length / 2) + "0000" + body
    private fun tcp(from: Int, to: Int, flags: Int, body: String = "", seq: Int = 1) = be16(from) + be16(to) + "%08x".format(seq) + "00000000" + "50" + "%02x".format(flags) + "ffff00000000" + body

    private val dnsAnswer = "1234818000010001" + "00000000" + "07" + str("example") + "03" + str("com") + "00" + "00010001" + "c00c" + "00010001" + "00000e10" + "0004" + "5db8d822"

    @Test fun dns() {
        val d = Dissection(ip(17, udp(53, 40000, dnsAnswer)), 101, detail = true)
        assertEquals("DNS", d.protocol)
        assertEquals("example.com is 93.184.216.34", d.info)
        assertEquals(listOf("93.184.216.34" to "example.com"), d.names)
        assertEquals(listOf("IPv4", "UDP", "DNS"), d.layers.map { it.title })
        val no = Dissection(ip(17, udp(53, 40000, "1234818300010000" + "00000000" + "01" + str("x") + "00" + "00010001")), 101)
        assertEquals("x: no such name", no.info)
        assertEquals("DNS: no such name", no.problem)
        // a name that points at itself must not hang
        Dissection(ip(17, udp(53, 40000, "1234010000010000" + "00000000" + "c00c" + "00010001")), 101)
    }

    @Test fun tlsServerName() {
        val name = "example.org"
        val sni = "0000" + be16(name.length + 5) + be16(name.length + 3) + "00" + be16(name.length) + str(name)
        val versions = "002b" + "0005" + "04" + "0304" + "0303"
        val rest = "0303" + "00".repeat(32) + "00" + "0002" + "1301" + "0100" + be16((sni + versions).length / 2) + sni + versions
        val hello = "01" + "%06x".format(rest.length / 2) + rest
        val d = Dissection(ip(6, tcp(50000, 443, 0x18, "160301" + be16(hello.length / 2) + hello)), 101, detail = true)
        assertEquals("TLS", d.protocol)
        assertEquals("Client hello to example.org", d.info)
        assertEquals(listOf("192.168.1.1" to "example.org"), d.names)
        assertTrue(d.layers.last().fields.contains("Version" to "TLS 1.3"))
    }

    @Test fun others() {
        val arp = Dissection(hex("ffffffffffff 0a0b0c0d0e0f 0806 0001080006040001 0a0b0c0d0e0f c0a80105 000000000000 c0a80101"), 1)
        assertEquals("Who has 192.168.1.1? Tell 192.168.1.5", arp.info)
        assertEquals("0a:0b:0c:0d:0e:0f", arp.srcMac)
        val http = Dissection(ip(6, tcp(80, 50000, 0x18, str("HTTP/1.1 404 Not Found\r\nServer: x\r\n\r\nhi"))), 101, detail = true)
        assertEquals("HTTP/1.1 404 Not Found", http.info)
        assertEquals("HTTP error 404", http.problem)
        assertEquals(listOf("Request" to "HTTP/1.1 404 Not Found", "Server" to "x"), http.layers.last().fields)
        assertEquals("Connection reset", Dissection(ip(6, tcp(80, 50000, 4)), 101).problem)
        assertEquals("WireGuard", Dissection(ip(17, udp(5000, 6000, "01000000" + "11".repeat(144))), 101).protocol)
        assertEquals("Opens a connection · 30 bytes", Dissection(ip(17, udp(50000, 443, "c000000001" + "22".repeat(25))), 101).info)
        // Ethernet pads short packets: the padding is not data
        val padded = hex("0a0b0c0d0e0f 0a0b0c0d0e0a 0800") + ip(6, tcp(80, 50000, 16)) + ByteArray(6)
        assertEquals("ACK", Dissection(padded, 1).info)
        val v6 = hex("60000000 0008 3a 40 20010db8000000000000000000000001 ff020000000000000000000000000002 8000000000010007")
        assertEquals("Ping, number 7", Dissection(v6, 101).info)
        assertEquals("2001:db8::1", Dissection(v6, 101).src)
    }

    @Test fun macFormattingMatchesTheOldFormatterForEveryByteAndShortHeaders() {
        for (value in 0..255) {
            val frame = ByteArray(14) { (value + it).toByte() }
            val decoded = Dissection(frame, 1)
            assertEquals(frame.take(6).joinToString(":") { "%02x".format(it) }, decoded.dstMac)
            assertEquals(frame.drop(6).take(6).joinToString(":") { "%02x".format(it) }, decoded.srcMac)
        }
        for (size in 0..11) {
            val decoded = Dissection(ByteArray(size), 1)
            assertEquals("Cut short", decoded.info)
            assertNull(decoded.srcMac)
            if (size < 6) assertNull(decoded.dstMac)
            else assertEquals("00:00:00:00:00:00", decoded.dstMac)
        }
    }

    @Test fun ipv6Text() {
        fun t(vararg w: Int) = Dissection.ip6Text(w)
        assertEquals("::", t(0, 0, 0, 0, 0, 0, 0, 0))
        assertEquals("::1", t(0, 0, 0, 0, 0, 0, 0, 1))
        assertEquals("fe80::", t(0xfe80, 0, 0, 0, 0, 0, 0, 0))
        assertEquals("1:0:2:0:3:0:4:0", t(1, 0, 2, 0, 3, 0, 4, 0))
        val r = Random(7)
        repeat(500) {
            val w = IntArray(8) { if (r.nextBoolean()) 0 else r.nextInt(0x10000) }
            val big = w.fold(java.math.BigInteger.ZERO) { a, x -> a.shiftLeft(16).or(java.math.BigInteger.valueOf(x.toLong())) }
            assertEquals(Cidr.compress(big), Dissection.ip6Text(w)) // the form the socket tables and the device list use
        }
    }

    @Test fun nothingInAPacketBreaksIt() {
        val r = Random(42)
        val seeds = listOf(ip(17, udp(53, 40000, dnsAnswer)), ip(6, tcp(1, 443, 0x18, "1603010100" + "01".repeat(90))),
            ip(17, udp(67, 68, "02".repeat(300))), ip(17, udp(5353, 5353, dnsAnswer)), ip(6, tcp(1, 80, 0x18, str("GET / HTTP/1.1\r\nHost: a\r\n\r\n"))))
        repeat(40_000) {
            val b = seeds[it % seeds.size].let { s -> s.copyOf(r.nextInt(s.size) + 1) }
            repeat(r.nextInt(6)) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }
            Dissection(b, listOf(101, 1, 113, 276, 0)[r.nextInt(5)], detail = true)
        }
    }

    @Test fun recordedOnAPhone() {
        val reader = PcapReader(javaClass.getResourceAsStream("/emulator.pcap")!!)
        val all = generateSequence { reader.next() }.map { it to Dissection(it.data, it.link) }.toList()
        assertTrue(all.size > 6)
        val pings = all.map { it.second }.filter { it.protocol == "ICMP" }
        assertEquals(listOf("Ping, number 1", "Ping reply, number 1", "Ping, number 2", "Ping reply, number 2", "Ping, number 3", "Ping reply, number 3"), pings.map { it.info })
        assertEquals("8.8.8.8", pings.first().dst)
        assertTrue(all.none { it.second.info.contains("cut short") })
    }

    @Test fun files() {
        val out = ByteArrayOutputStream()
        val w = PcapWriter(out, 101)
        val at = w.packet(RawPacket(1_700_000_000_123_456, 99, hex("010203"), 101))
        w.packet(RawPacket(1_700_000_001_000_000, 2, hex("0405"), 101))
        val bytes = out.toByteArray()
        assertEquals(40L, at)
        assertEquals(1, bytes[40].toInt())
        val r = PcapReader(ByteArrayInputStream(bytes))
        r.next()!!.let { assertEquals(1_700_000_000_123_456, it.micros); assertEquals(99, it.length); assertEquals(3, it.data.size); assertEquals(101, it.link) }
        assertEquals(2, r.next()!!.data.size)
        assertNull(r.next())
        // cut off in the middle of a packet
        val cut = PcapReader(ByteArrayInputStream(bytes.copyOf(bytes.size - 1)))
        cut.next()
        assertNull(cut.next())
        for (bad in listOf("error: no such interface\n", "hello world, not a capture")) {
            try { PcapReader(ByteArrayInputStream(bad.toByteArray())); fail() } catch (e: IOException) { assertTrue(e.message!!, e.message!! == "no such interface" || "not a packet capture" in e.message!!) }
        }
    }

    @Test fun replayPreservesFlowDirectionIdentityAndPacketBytes() {
        val packets = listOf(
            ip(17, udp(50000, 6000, "aabb")),
            ip(17, udp(50000, 6000, "ccdd")),
            ip(17, udp(6000, 50000, "eeff"), src = "c0a80101", dst = "c0a80105"),
            ip(17, udp(50001, 6000, "1122")),
            ip(17, udp(50000, 50000, "3344"), dst = "c0a80105"),
            ip(17, udp(50000, 50000, "5566"), dst = "c0a80105"),
            ip(1, "0800000000010001"),
        )
        val out = ByteArrayOutputStream()
        val writer = PcapWriter(out, 101)
        packets.forEachIndexed { i, bytes ->
            writer.packet(RawPacket(i.toLong(), bytes.size, bytes, 101))
        }

        val file = folder.newFile()
        val capture = Capture(file, "Replay", live = false)
        assertFalse(capture.hasUnownedFlows())
        try {
            capture.read(ByteArrayInputStream(out.toByteArray()), Long.MAX_VALUE, Int.MAX_VALUE)
        } finally {
            capture.finish(null)
        }

        val (first, separate, self) = capture.flows()
        assertEquals(3, capture.flows().size)
        assertEquals(listOf(3, 1, 2), capture.flows().map { it.packets })
        assertEquals(listOf("192.168.1.5", 50000, "192.168.1.1", 6000), listOf(first.a, first.aPort, first.b, first.bPort))
        assertEquals(50001, separate.aPort)
        assertEquals(self.a, self.b)
        assertEquals(self.aPort, self.bPort)
        listOf(first, first, first, separate, self, self, null).forEachIndexed { i, flow ->
            val packet = capture.packet(i)
            assertSame(flow, packet.flow)
            assertEquals(i + 1, packet.number)
            assertArrayEquals(packets[i], capture.bytes(packet))
        }
        assertEquals(packets.size, capture.count)
        assertArrayEquals(out.toByteArray(), file.readBytes())
        assertTrue(capture.hasUnownedFlows())
        capture.flows().forEach { it.uid = 10100 }
        assertFalse(capture.hasUnownedFlows())
    }

    @Test fun wiresharkFiles() {
        val section = "0a0d0d0a 1c000000 4d3c2b1a 01000000 ffffffffffffffff 1c000000"
        val nic = "01000000 20000000 6500 0000 00000400 0900 0100 09000000 00000000 20000000" // nanosecond clock
        val packet = "06000000 24000000 00000000 00000000 00ca9a3b 03000000 03000000 01020300 24000000"
        val r = PcapReader(ByteArrayInputStream(hex(section + nic + packet)))
        r.next()!!.let { assertEquals(1_000_000L, it.micros); assertEquals(3, it.data.size); assertEquals(101, it.link) }
        assertNull(r.next())
    }

    @Test fun rejectsOversizedPcapPacketBeforeReadingItsBody() {
        val out = ByteArrayOutputStream()
        val writer = PcapWriter(out, 101)
        writer.packet(RawPacket(0, 0, byteArrayOf(), 101))
        val bytes = out.toByteArray()
        // Captured length is the third little-endian word of the first packet header.
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(32, Int.MAX_VALUE)
        val reader = PcapReader(ByteArrayInputStream(bytes))
        org.junit.Assert.assertThrows(IOException::class.java) { reader.next() }
    }

    @Test fun simplePcapngPacketExcludesPadding() {
        val section = "0a0d0d0a 1c000000 4d3c2b1a 01000000 ffffffffffffffff 1c000000"
        val nic = "01000000 14000000 65000000 03000000 14000000"
        val packet = "03000000 14000000 64000000 01020300 14000000"
        val raw = PcapReader(ByteArrayInputStream(hex(section + nic + packet))).next()!!
        assertEquals(100, raw.length)
        org.junit.Assert.assertArrayEquals(hex("010203"), raw.data)
    }

    private val context = object : FilterContext {
        override fun name(address: String) = if (address == "192.168.1.9") "Living room TV" else null
        override fun app(uid: Int) = if (uid == 10100) "Signal" else null
        override fun sameDevice(address: String) = if (address == "192.168.1.9") setOf("fe80::9", "aa:bb:cc:00:00:09") else emptySet()
    }

    private fun packet(protocol: String = "TLS", transport: String? = "TCP", src: String = "192.168.1.5", srcPort: Int = 50000, dst: String = "192.168.1.9", dstPort: Int = 443,
        length: Int = 500, info: String = "Client hello to example.org", problem: String? = null, uid: Int = 10100) =
        Packet(1, 0, length, length, 0, 1, protocol, transport, src, srcPort, dst, dstPort, "02:00:00:00:00:05", "02:00:00:00:00:09", info, problem, Flow("TCP", src, srcPort, dst, dstPort).also { it.uid = uid })

    private fun shows(filter: String, p: Packet = packet()) = CaptureFilter.parse(filter).matches(p, context)

    @Test fun filters() {
        for (f in listOf("", "tls", "TCP", "web", "port 443", "app signal", "living", "example.org", "192.168.1.9", "host 192.168.1.5", "not dns", "!dns", "dns or tls",
            "tcp port 443", "tcp and not port 80", "(dns or tls) and app sig", "ip.addr == 192.168.1.9", "tcp.port==443", "frame.len > 400", "ip.src != 192.168.1.9",
            "udp.port == 53 or tcp.port == 443", "ip.dst contains 168.1")) assertTrue(f, shows(f))
        for (f in listOf("udp", "dns", "port 80", "app whatsapp", "192.168.1.90", "not tls", "dns and tls", "ip.src == 192.168.1.9", "udp.port == 443", "frame.len < 400", "port != 443", "problems", "broadcast"))
            assertFalse(f, shows(f))
        // the same device by another of its addresses
        assertTrue(shows("192.168.1.9", packet(dst = "fe80::9")))
        assertTrue(shows("problems", packet(problem = "Connection reset")))
        assertTrue(shows("broadcast", packet(dst = "224.0.0.251")))
        for (f in listOf("(tls", "tls)", "tls or", "not", "ip.addr ==", "bogus.field == 3", "tcp.port == x"))
            try { CaptureFilter.parse(f); fail(f) } catch (e: IllegalArgumentException) { }
    }

    @Test fun retransmissions() {
        val f = Flow("TCP", "a", 1, "b", 2)
        assertFalse(f.repeats(true, 100, 0, Dissection.SYN))
        assertFalse(f.repeats(true, 101, 50, Dissection.ACK))
        assertFalse(f.repeats(true, 151, 50, Dissection.ACK))
        assertTrue(f.repeats(true, 101, 50, Dissection.ACK))
        assertFalse(f.repeats(true, 201, 0, Dissection.ACK))
        assertFalse(f.repeats(true, 200, 1, Dissection.ACK)) // a keep-alive
        assertFalse(f.repeats(false, 900, 10, Dissection.ACK))
        // past the end of the number range
        assertFalse(f.repeats(false, 0xfffffff0L, 0x20, Dissection.SYN))
        assertFalse(f.repeats(false, 0x11, 10, Dissection.ACK))
        assertTrue(f.repeats(false, 0xfffffff1L, 0x20, Dissection.ACK))
    }
}
