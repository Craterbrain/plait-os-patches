package app.plait.scan

/** One protocol in a packet: what it says, and which bytes ([start] until [end]) say it. */
class Layer(val title: String, val start: Int, val end: Int) {
    val fields = ArrayList<Pair<String, String>>()
}

/**
 * What a packet is, from its bytes: addresses, protocol, a one-line summary and (with [detail]) every layer's fields.
 * Packets come from the network, so nothing in them is trusted: a length that points past the end stops the reading
 * there, and whatever was understood up to then is shown.
 */
class Dissection(private val b: ByteArray, link: Int, private val detail: Boolean = false) {
    var protocol = "Unknown"; private set
    /** TCP or UDP. */
    var transport: String? = null; private set
    /** IP addresses, or MAC addresses in a packet that has no IP. */
    var src = ""; private set
    var dst = ""; private set
    var srcMac: String? = null; private set
    var dstMac: String? = null; private set
    var srcPort = 0; private set
    var dstPort = 0; private set
    var info = ""; private set
    /** Why this packet may be a sign of trouble. */
    var problem: String? = null; private set
    /** Addresses whose names this packet gives away (a DNS answer, the name in a TLS hello). */
    val names = ArrayList<Pair<String, String>>()
    val layers = ArrayList<Layer>()

    /** TCP's numbers, for following a connection. */
    var seq = 0L; private set
    var flags = 0; private set
    /** What TCP or UDP carries. */
    var payload = 0 until 0; private set
    /** The part of it the IP header says there is, when not all of it was recorded. */
    var payloadLength = 0; private set

    private var end = b.size

    init {
        try {
            when (link) {
                1 -> ethernet()
                12, 14, 101, 228, 229 -> ip(0)
                0, 108 -> ip(4)
                113 -> etherType(u16(14), 16)
                276 -> etherType(u16(0), 20)
                else -> { protocol = "Link $link"; info = "A kind of network Scan does not read" }
            }
        } catch (e: IndexOutOfBoundsException) {
            info = if (info.isEmpty()) "Cut short" else "$info (cut short)"
        }
    }

    // ---------------------------------------------------------------- bytes

    private fun u8(o: Int): Int {
        if (o < 0 || o >= end) throw IndexOutOfBoundsException()
        return b[o].toInt() and 0xff
    }

    private fun u16(o: Int) = u8(o) shl 8 or u8(o + 1)
    private fun u32(o: Int) = u16(o).toLong() shl 16 or u16(o + 2).toLong()
    private fun hex(o: Int, n: Int) = (0 until n).joinToString("") { "%02x".format(u8(o + it)) }
    private fun mac(o: Int) = buildString(17) {
        for (i in 0 until 6) {
            val byte = u8(o + i)
            if (i != 0) append(':')
            append(HEX_DIGITS[byte ushr 4])
            append(HEX_DIGITS[byte and 0xf])
        }
    }
    private fun ip4(o: Int) = "${u8(o)}.${u8(o + 1)}.${u8(o + 2)}.${u8(o + 3)}"
    private fun ip6(o: Int) = ip6Text(IntArray(8) { u16(o + it * 2) })

    /** Text as it may be shown: control characters would break the row it is in. */
    private fun text(o: Int, n: Int): String = buildString {
        for (i in o until minOf(o + n, end)) u8(i).let { append(if (it in 32..126) it.toChar() else '·') }
    }

    private fun layer(title: String, start: Int, stop: Int = end) {
        val from = start.coerceAtMost(b.size)
        if (detail) layers += Layer(title, from, stop.coerceIn(from, b.size))
    }

    private inline fun field(name: String, value: () -> Any) {
        if (detail) layers.lastOrNull()?.fields?.add(name to value().toString())
    }

    // ---------------------------------------------------------------- link and network

    private fun ethernet() {
        dstMac = mac(0); srcMac = mac(6)
        src = srcMac!!; dst = dstMac!!
        var p = 12
        var type = u16(p)
        while (type == 0x8100 || type == 0x88a8) { p += 4; type = u16(p) }
        layer("Ethernet", 0, p + 2)
        field("From") { srcMac!! }
        field("To") { dstMac!! }
        if (p > 12) field("VLAN") { u16(p - 2) and 0xfff }
        etherType(type, p + 2)
    }

    private fun etherType(type: Int, p: Int) {
        when {
            type == 0x0800 || type == 0x86dd -> ip(p)
            type == 0x0806 -> arp(p)
            type == 0x888e -> { protocol = "EAPOL"; info = "Wi-Fi sign-in"; layer(protocol, p) }
            type == 0x88cc -> { protocol = "LLDP"; info = "A switch announcing itself"; layer(protocol, p) }
            type < 0x600 -> { protocol = "LLC"; info = "$type bytes"; layer(protocol, p) }
            else -> { protocol = "0x%04x".format(type); info = "${b.size - p} bytes"; layer("Type $protocol", p) }
        }
    }

    private fun arp(p: Int) {
        protocol = "ARP"
        val op = u16(p + 6)
        layer("ARP", p, p + 28)
        val from = ip4(p + 14)
        val to = ip4(p + 24)
        src = from; dst = to
        info = when {
            from == to -> "$from is at ${mac(p + 8)}"
            op == 1 -> "Who has $to? Tell $from"
            op == 2 -> "$from is at ${mac(p + 8)}"
            else -> "Operation $op"
        }
        field("Operation") { if (op == 1) "Request" else if (op == 2) "Reply" else "$op" }
        field("Sender") { "$from  ${mac(p + 8)}" }
        field("Target") { "$to  ${mac(p + 18)}" }
    }

    private fun ip(p: Int) = when (u8(p) shr 4) {
        4 -> ip4Header(p)
        6 -> ip6Header(p)
        else -> { protocol = "Unknown"; info = "Not an IP packet" }
    }

    private fun ip4Header(p: Int) {
        val header = (u8(p) and 15) * 4
        val total = u16(p + 2)
        val declared = if (total >= header) p + total else b.size // 0 when the phone lets the network chip split it up
        src = ip4(p + 12); dst = ip4(p + 16)
        val fragment = u16(p + 6) and 0x1fff
        protocol = "IPv4"
        layer("IPv4", p, p + header)
        field("From") { src }
        field("To") { dst }
        field("Time to live") { u8(p + 8) }
        field("Length") { total }
        field("Identification") { "0x%04x".format(u16(p + 4)) }
        val bits = u16(p + 6)
        if (bits and 0x4000 != 0) field("Flags") { "Don't fragment" }
        if (u8(p + 1) != 0) field("Service class") { "DSCP ${u8(p + 1) shr 2}, ECN ${u8(p + 1) and 3}" }
        end = minOf(b.size, declared)
        if (fragment != 0) { info = "Fragment at ${fragment * 8}"; return }
        transport(u8(p + 9), p + header, declared)
    }

    private fun ip6Header(p: Int) {
        src = ip6(p + 8); dst = ip6(p + 24)
        protocol = "IPv6"
        var next = u8(p + 6)
        var at = p + 40
        val length = u16(p + 4)
        val declared = if (length > 0) at + length else b.size
        layer("IPv6", p, at)
        field("From") { src }
        field("To") { dst }
        field("Hop limit") { u8(p + 7) }
        field("Payload") { "$length bytes" }
        end = minOf(b.size, declared)
        while (next == 0 || next == 43 || next == 60 || next == 44) {
            if (next == 44) {
                val fragment = u16(at + 2) shr 3
                if (fragment != 0) { info = "Fragment at ${fragment * 8}"; return }
                next = u8(at); at += 8
            } else {
                next = u8(at); at += (u8(at + 1) + 1) * 8
            }
        }
        transport(next, at, declared)
    }

    private fun transport(number: Int, p: Int, declared: Int) {
        when (number) {
            1 -> icmp(p)
            2 -> { protocol = "IGMP"; info = "Multicast group membership"; layer("IGMP", p); field("Type") { "0x%02x".format(u8(p)) } }
            6 -> tcp(p, declared)
            17 -> udp(p, declared)
            47 -> { protocol = "GRE"; info = "Tunnel"; layer("GRE", p) }
            50 -> { protocol = "ESP"; info = "Encrypted (IPsec)"; layer("ESP", p); field("SPI") { "0x" + hex(p, 4) } }
            58 -> icmp6(p)
            else -> { protocol = "IP $number"; info = "${end - p} bytes"; layer("IP protocol $number", p) }
        }
    }

    private fun icmp(p: Int) {
        protocol = "ICMP"
        val type = u8(p)
        val code = u8(p + 1)
        layer("ICMP", p)
        info = when (type) {
            0 -> "Ping reply, number ${u16(p + 6)}"
            8 -> "Ping, number ${u16(p + 6)}"
            3 -> listOf("Network unreachable", "Host unreachable", "Protocol unreachable", "Port unreachable", "Packet too large").getOrElse(code) { "Unreachable ($code)" }
            5 -> "Use another route"
            11 -> "Time to live ran out"
            else -> "Type $type, code $code"
        }
        if (type == 3) problem = info
        field("Type") { "$type, code $code" }
        field("Meaning") { info }
        if (type == 0 || type == 8) field("Identifier") { u16(p + 4) }
    }

    private fun icmp6(p: Int) {
        protocol = "ICMPv6"
        val type = u8(p)
        val code = u8(p + 1)
        layer("ICMPv6", p)
        info = when (type) {
            1 -> "Destination unreachable ($code)"
            2 -> "Packet too large: ${u32(p + 4)} bytes at most"
            3 -> "Hop limit ran out"
            128 -> "Ping, number ${u16(p + 6)}"
            129 -> "Ping reply, number ${u16(p + 6)}"
            130, 131, 132, 143 -> "Multicast group membership"
            133 -> "Looking for a router"
            134 -> "Router announcing itself"
            135 -> "Who has ${ip6(p + 8)}?"
            136 -> "${ip6(p + 8)} is here"
            137 -> "Use another route"
            else -> "Type $type, code $code"
        }
        if (type == 1) problem = info
        field("Type") { "$type, code $code" }
        field("Meaning") { info }
    }

    // ---------------------------------------------------------------- transport

    private fun tcp(p: Int, declared: Int) {
        protocol = "TCP"; transport = "TCP"
        srcPort = u16(p); dstPort = u16(p + 2)
        seq = u32(p + 4)
        flags = u8(p + 13)
        val start = p + (u8(p + 12) shr 4) * 4
        if (start < p + 20) throw IndexOutOfBoundsException()
        payloadLength = (declared - start).coerceAtLeast(0)
        payload = minOf(start, end) until end
        val window = u16(p + 14)
        val set = FLAGS.filterIndexed { i, _ -> flags shr i and 1 != 0 }.joinToString(" ")
        info = if (payloadLength > 0) "$set · ${"%,d".format(payloadLength)} bytes" else set
        if (flags and RST != 0) problem = if (seq == 0L && flags and ACK != 0) "Connection refused" else "Connection reset"
        else if (window == 0 && flags and (SYN or FIN) == 0) problem = "Receiver is full"
        layer("TCP", p, start)
        field("Ports") { "$srcPort → $dstPort" }
        field("Flags") { set }
        field("Sequence") { seq }
        if (flags and ACK != 0) field("Acknowledges") { u32(p + 8) }
        field("Window") { window }
        field("Data") { "$payloadLength bytes" }
        if (detail) tcpOptions(p + 20, start)
        if (payload.isEmpty()) return
        val s = payload.first
        when {
            srcPort == 53 || dstPort == 53 -> if (end - s > 14) dns(s + 2, "DNS")
            u8(s) in 20..23 && end - s > 5 && u8(s + 1) == 3 -> tls(s)
            else -> http(s)
        }
    }

    private fun tcpOptions(from: Int, until: Int) {
        var p = from
        while (p < until) {
            val kind = u8(p)
            if (kind == 0) break
            if (kind == 1) { p++; continue }
            val n = u8(p + 1)
            if (n < 2) break
            when (kind) {
                2 -> field("Largest segment") { u16(p + 2) }
                3 -> field("Window scale") { "× ${1 shl u8(p + 2).coerceAtMost(14)}" }
                4 -> field("Selective ACK") { "supported" }
            }
            p += n
        }
    }

    private fun udp(p: Int, declared: Int) {
        protocol = "UDP"; transport = "UDP"
        srcPort = u16(p); dstPort = u16(p + 2)
        val s = p + 8
        payloadLength = (declared - s).coerceAtLeast(0)
        payload = minOf(s, end) until end
        info = "${"%,d".format(payloadLength)} bytes"
        layer("UDP", p, s)
        field("Ports") { "$srcPort → $dstPort" }
        field("Data") { "$payloadLength bytes" }
        if (payload.isEmpty()) return
        fun on(port: Int) = srcPort == port || dstPort == port
        when {
            on(53) -> dns(s, "DNS")
            on(5353) -> dns(s, "mDNS")
            on(5355) -> dns(s, "LLMNR")
            on(67) || on(68) -> dhcp(s)
            on(123) && payloadLength >= 48 -> ntp(s)
            on(1900) -> { http(s); protocol = "SSDP"; if (info.startsWith("M-SEARCH")) info = "Looking for devices" else if (info.startsWith("NOTIFY")) info = "A device announcing itself" }
            on(137) -> named("NetBIOS", "Windows name lookup", s)
            on(443) -> quic(s)
            payloadLength >= 20 && u8(s) < 4 && end - s >= 8 && u32(s + 4) == 0x2112A442L -> stun(s)
            on(51820) || (payloadLength >= 32 && u8(s) in 1..4 && u8(s + 1) == 0 && u8(s + 2) == 0 && u8(s + 3) == 0 && sizeFitsWireGuard(s)) -> wireGuard(s)
        }
    }

    private fun named(name: String, what: String, s: Int) {
        protocol = name; info = what
        layer(name, s)
    }

    // ---------------------------------------------------------------- what they carry

    private fun sizeFitsWireGuard(s: Int) = when (u8(s)) {
        1 -> payloadLength == 148
        2 -> payloadLength == 92
        3 -> payloadLength == 64
        else -> payloadLength % 16 == 0
    }

    private fun wireGuard(s: Int) = named("WireGuard", when (u8(s)) {
        1 -> "Starts a tunnel session"
        2 -> "Accepts a tunnel session"
        3 -> "Cookie"
        else -> "Encrypted tunnel data, ${"%,d".format(payloadLength)} bytes"
    }, s)

    private fun stun(s: Int) {
        val type = u16(s)
        named("STUN", when (type) { 0x0001 -> "Asks for its public address"; 0x0101 -> "Gives the public address"; else -> "Type 0x%04x".format(type) }, s)
    }

    private fun ntp(s: Int) {
        val mode = u8(s) and 7
        named("NTP", when (mode) { 3 -> "Asks for the time"; 4 -> "Gives the time"; else -> "Mode $mode" }, s)
        field("Version") { u8(s) shr 3 and 7 }
        field("Stratum") { u8(s + 1) }
    }

    private fun quic(s: Int) {
        val first = u8(s)
        if (first and 0x40 == 0) return
        val version = if (first and 0x80 != 0) u32(s + 1) else 0
        val what = when {
            first and 0x80 == 0 -> "Encrypted data"
            version == 1L -> listOf("Opens a connection", "Early data", "Handshake", "Retry")[first shr 4 and 3]
            else -> "Handshake, version 0x%08x".format(version)
        }
        named("QUIC", "$what · ${"%,d".format(payloadLength)} bytes", s)
        field("Packet") { what }
        if (version != 0L) field("Version") { version }
    }

    private fun tls(s: Int) {
        protocol = "TLS"
        val type = u8(s)
        val length = u16(s + 3)
        layer("TLS", s, minOf(end, s + 5 + length))
        field("Record") { listOf("Change cipher", "Alert", "Handshake", "Encrypted data")[type - 20] }
        when (type) {
            20 -> info = "Switches to encryption"
            21 -> {
                val readable = length == 2
                info = if (readable) "Alert ${u8(s + 6)}" else "Encrypted alert"
                if (readable && u8(s + 5) == 2) problem = "TLS failed (alert ${u8(s + 6)})"
            }
            22 -> hello(s + 5)
            else -> info = "Encrypted data · ${"%,d".format(payloadLength)} bytes"
        }
    }

    private fun hello(p: Int) {
        val kind = u8(p)
        info = when (kind) {
            1 -> "Client hello"; 2 -> "Server hello"; 11 -> "Certificate"; 12 -> "Server key exchange"; 14 -> "Server hello done"
            16 -> "Client key exchange"; else -> "Encrypted handshake"
        }
        field("Handshake") { info }
        if (kind != 1 && kind != 2) return
        var version = u16(p + 4)
        var x = p + 38
        x += 1 + u8(x)
        if (kind == 1) {
            val ciphers = u16(x)
            field("Ciphers offered") { ciphers / 2 }
            x += 2 + ciphers
            x += 1 + u8(x)
        } else {
            val cipher = u16(x)
            field("Cipher") { CIPHERS[cipher] ?: "0x%04x".format(cipher) }
            x += 3
        }
        val stop = x + 2 + u16(x)
        x += 2
        while (x + 4 <= stop) {
            val ext = u16(x)
            val n = u16(x + 2)
            val d = x + 4
            when {
                ext == 0 && kind == 1 && n > 5 -> {
                    val host = text(d + 5, u16(d + 3))
                    if (host.isNotEmpty()) {
                        info = "Client hello to $host"
                        field("Server name") { host }
                        names += dst to host
                    }
                }
                ext == 16 && n > 3 -> field("Application") { text(d + 3, u8(d + 2)) }
                ext == 43 && kind == 2 -> version = u16(d)
                ext == 43 && kind == 1 -> version = (d + 1 until d + 1 + u8(d) step 2).map { u16(it) }.filter { it in 0x301..0x304 }.maxOrNull() ?: version
            }
            x = d + n
        }
        field("Version") { TLS_VERSIONS[version] ?: "0x%04x".format(version) }
    }

    private fun http(s: Int) {
        val head = text(s, 8)
        if (METHODS.none { head.startsWith(it) }) return
        protocol = "HTTP"
        val lines = ArrayList<String>()
        var p = s
        while (p < end && lines.size < 60) {
            var e = p
            while (e < end && u8(e) != 10) e++
            val line = text(p, e - p).trimEnd('·')
            if (line.isEmpty()) break
            lines += line
            p = e + 1
        }
        info = lines.first()
        layer("HTTP", s)
        field("Request") { lines.first() }
        for (l in lines.drop(1)) {
            val colon = l.indexOf(':')
            if (colon <= 0) continue
            val name = l.substring(0, colon)
            val value = l.substring(colon + 1).trim()
            field(name) { value }
            if (name.equals("host", true) && transport == "TCP" && value.any { it.isLetter() } && ':' !in value) names += dst to value
        }
        if (head.startsWith("HTTP/")) lines.first().split(' ').getOrNull(1)?.toIntOrNull()?.let { if (it >= 400) problem = "HTTP error $it" }
    }

    private fun dhcp(s: Int) {
        protocol = "DHCP"
        layer("DHCP", s)
        val yours = ip4(s + 16)
        val client = mac(s + 28)
        field("Client") { client }
        if (yours != "0.0.0.0") field("Address") { yours }
        var type = 0
        var host: String? = null
        var p = s + 240
        while (u8(p) != 255) {
            if (u8(p) == 0) { p++; continue }
            val n = u8(p + 1)
            val d = p + 2
            when (u8(p)) {
                53 -> type = u8(d)
                12 -> { host = text(d, n); field("Host name") { host!! } }
                1 -> field("Subnet mask") { ip4(d) }
                3 -> field("Router") { ip4(d) }
                6 -> field("DNS servers") { (0 until n / 4).joinToString { ip4(d + it * 4) } }
                50 -> field("Asks for") { ip4(d) }
                51 -> field("Lease") { "${u32(d)} seconds" }
                60 -> field("Device class") { text(d, n) }
            }
            p = d + n
        }
        val name = listOf("", "Discover", "Offer", "Request", "Decline", "Acknowledge", "Refuse", "Release", "Inform").getOrElse(type) { "Type $type" }
        info = listOfNotNull(name, yours.takeIf { it != "0.0.0.0" }, host ?: client).joinToString(" · ")
        if (type == 6) problem = "Address refused"
        field("Message") { name }
    }

    /** A DNS name at [from], and where the bytes after it are. */
    private fun dnsName(base: Int, from: Int): Pair<String, Int> {
        val out = StringBuilder()
        var p = from
        var after = -1
        var jumps = 0
        while (true) {
            val n = u8(p)
            when {
                n == 0 -> return out.toString().ifEmpty { "." } to if (after >= 0) after else p + 1
                n and 0xc0 == 0xc0 -> {
                    if (after < 0) after = p + 2
                    if (++jumps > 20) throw IndexOutOfBoundsException()
                    p = base + (u16(p) and 0x3fff)
                }
                else -> {
                    if (out.isNotEmpty()) out.append('.')
                    out.append(text(p + 1, n))
                    if (out.length > 255) throw IndexOutOfBoundsException()
                    p += 1 + n
                }
            }
        }
    }

    private fun dns(s: Int, name: String) {
        protocol = name
        layer(name, s)
        val bits = u16(s + 2)
        val answer = bits and 0x8000 != 0
        val questions = u16(s + 4)
        val answers = u16(s + 6)
        var p = s + 12
        var asked = ""
        var askedType = 0
        repeat(questions.coerceAtMost(30)) { i ->
            val (n, after) = dnsName(s, p)
            if (i == 0) { asked = n; askedType = u16(after) }
            field("Question") { "$n  ${dnsType(u16(after))}" }
            p = after + 4
        }
        info = if (answer) "Answer for $asked" else "$asked ${dnsType(askedType)}?" + if (questions > 1) " and ${questions - 1} more" else ""
        val code = bits and 15
        if (answer && code != 0 && name == "DNS") {
            val why = mapOf(2 to "server failed", 3 to "no such name", 5 to "refused")[code] ?: "error $code"
            info = "$asked: $why"; problem = "DNS: $why"
        }
        val found = ArrayList<String>()
        val extra = if (name == "mDNS" && answer) u16(s + 8) + u16(s + 10) else 0
        repeat((answers + extra).coerceAtMost(60)) {
            val (owner, after) = dnsName(s, p)
            val type = u16(after)
            val n = u16(after + 8)
            val d = after + 10
            val value = when {
                type == 1 && n == 4 -> ip4(d)
                type == 28 && n == 16 -> ip6(d)
                type == 5 || type == 12 || type == 2 -> dnsName(s, d).first
                type == 33 -> dnsName(s, d + 6).first + ":" + u16(d + 4)
                type == 16 -> text(d, n)
                else -> "$n bytes"
            }
            if (type == 1 || type == 28) names += value to (if (name == "DNS" && asked.length > 1) asked else owner)
            if (found.size < 3 && (type == 1 || type == 28 || type == 12 || type == 33)) found += value
            field(dnsType(type)) { "$owner  $value" }
            p = d + n
            if (found.isNotEmpty()) info = (asked.ifEmpty { owner }) + " is " + found.joinToString()
        }
    }

    companion object {
        private const val HEX_DIGITS = "0123456789abcdef"
        const val FIN = 1
        const val SYN = 2
        const val RST = 4
        const val ACK = 16
        private val FLAGS = listOf("FIN", "SYN", "RST", "PSH", "ACK", "URG", "ECE", "CWR")
        private val METHODS = listOf("GET ", "POST ", "HEAD ", "PUT ", "DELETE ", "OPTIONS ", "PATCH ", "CONNECT ", "HTTP/1.", "M-SEARCH", "NOTIFY ", "SUBSCRIB")
        private val TLS_VERSIONS = mapOf(0x301 to "TLS 1.0", 0x302 to "TLS 1.1", 0x303 to "TLS 1.2", 0x304 to "TLS 1.3")
        private val CIPHERS = mapOf(0x1301 to "AES-128-GCM", 0x1302 to "AES-256-GCM", 0x1303 to "ChaCha20-Poly1305",
            0xc02b to "ECDHE-ECDSA AES-128-GCM", 0xc02c to "ECDHE-ECDSA AES-256-GCM", 0xc02f to "ECDHE-RSA AES-128-GCM", 0xc030 to "ECDHE-RSA AES-256-GCM",
            0xcca8 to "ECDHE-RSA ChaCha20", 0xcca9 to "ECDHE-ECDSA ChaCha20")
        private val DNS_TYPES = mapOf(1 to "A", 2 to "NS", 5 to "CNAME", 6 to "SOA", 12 to "PTR", 15 to "MX", 16 to "TXT", 28 to "AAAA", 33 to "SRV", 41 to "EDNS", 47 to "NSEC",
            64 to "SVCB", 65 to "HTTPS", 255 to "ANY")

        private fun dnsType(t: Int) = DNS_TYPES[t] ?: "type $t"

        /** IPv6 as it is written: the longest run of zeros (two or more) left out. */
        fun ip6Text(w: IntArray): String {
            var best = -1
            var bestLength = 1
            var i = 0
            while (i < 8) {
                var j = i
                while (j < 8 && w[j] == 0) j++
                if (j - i > bestLength) { best = i; bestLength = j - i }
                i = maxOf(j, i + 1)
            }
            fun part(from: Int, until: Int) = (from until until).joinToString(":") { Integer.toHexString(w[it]) }
            return if (best < 0) part(0, 8) else part(0, best) + "::" + part(best + bestLength, 8)
        }
    }
}
