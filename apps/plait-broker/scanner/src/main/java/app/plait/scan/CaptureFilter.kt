package app.plait.scan

/** One end-to-end connection (or exchange of datagrams) and everything seen of it. [a] sent the first packet. */
class Flow(val transport: String, val a: String, val aPort: Int, val b: String, val bPort: Int) {
    @Volatile var packets = 0
    @Volatile var bytes = 0L
    @Volatile var problems = 0
    @Volatile var lastMicros = 0L
    /** The app it belongs to; -1 until known. */
    @Volatile var uid = -1
    /** The best word for what it carries (TLS rather than TCP, once seen). */
    @Volatile var protocol = transport
    /** The byte each side should send next, by direction: an earlier one again is a retransmission. */
    private val next = LongArray(2) { -1 }

    /** Counts a TCP segment; true if it repeats bytes already seen. */
    fun repeats(fromA: Boolean, seq: Long, length: Int, flags: Int): Boolean {
        val i = if (fromA) 0 else 1
        val end = seq + length + if (flags and (Dissection.SYN or Dissection.FIN) != 0) 1 else 0
        val known = next[i]
        if (known < 0 || flags and Dissection.SYN != 0) { next[i] = end and MASK; return false }
        val ahead = (end - known).toInt()
        if (ahead > 0) { next[i] = end and MASK; return false }
        // One byte before the next is a keep-alive, not a loss
        return length > 1 || (length == 1 && seq != ((known - 1) and MASK))
    }

    private companion object { const val MASK = 0xffffffffL }
}

/** A captured packet, ready to list; its bytes stay in the capture's file at [offset]. */
class Packet(
    val number: Int, val micros: Long, val length: Int, val stored: Int, val offset: Long, val link: Int,
    val protocol: String, val transport: String?,
    val src: String, val srcPort: Int, val dst: String, val dstPort: Int, val srcMac: String?, val dstMac: String?,
    val info: String, val problem: String?, val flow: Flow?,
) {
    val broadcast get() = dstMac?.let { it.substring(1, 2).toInt(16) and 1 == 1 } == true || dst.startsWith("224.") || dst.startsWith("239.") || dst.startsWith("ff0") || dst == "255.255.255.255"
}

/** What a filter needs to know beyond the packet. */
interface FilterContext {
    /** The name shown for an address, if it has one. */
    fun name(address: String): String?
    fun app(uid: Int): String?
    /** The other addresses (IPv6, MAC) of the device that has this one. */
    fun sameDevice(address: String): Set<String>
}

/**
 * Which packets to show. Plain words are enough: a protocol (dns), an address or a name, "port 443", "app signal",
 * "problems"; words after each other must all match, and "or", "not" and brackets work. Wireshark's common fields do
 * too (ip.addr == 192.168.1.1, tcp.port == 443, frame.len > 1000).
 */
class CaptureFilter private constructor(private val test: (Packet, FilterContext) -> Boolean) {
    fun matches(p: Packet, context: FilterContext) = test(p, context)

    private class Parser(private val tokens: List<String>) {
        private var i = 0
        private fun peek() = tokens.getOrNull(i)?.lowercase()

        fun whole(): (Packet, FilterContext) -> Boolean {
            val r = any()
            if (i < tokens.size) throw IllegalArgumentException("A bracket too many")
            return r
        }

        private fun any(): (Packet, FilterContext) -> Boolean {
            var left = all()
            while (peek() == "or" || peek() == "||") {
                i++
                val l = left
                val r = all()
                left = { p, c -> l(p, c) || r(p, c) }
            }
            return left
        }

        private fun all(): (Packet, FilterContext) -> Boolean {
            var left = one()
            while (i < tokens.size && peek() != "or" && peek() != "||" && peek() != ")") {
                if (peek() == "and" || peek() == "&&") i++
                val l = left
                val r = one()
                left = { p, c -> l(p, c) && r(p, c) }
            }
            return left
        }

        private fun one(): (Packet, FilterContext) -> Boolean {
            val t = tokens.getOrNull(i++) ?: throw IllegalArgumentException("Something is missing at the end")
            val w = t.lowercase()
            if (w == "not" || w == "!") { val x = one(); return { p, c -> !x(p, c) } }
            if (w == "(") {
                val x = any()
                if (peek() != ")") throw IllegalArgumentException("A bracket is not closed")
                i++
                return x
            }
            if (w == ")") throw IllegalArgumentException("A bracket too many")
            if (peek() in OPERATORS) {
                val op = tokens[i++].lowercase()
                val value = tokens.getOrNull(i++)?.trim('"') ?: throw IllegalArgumentException("$w $op what?")
                return compare(w, op, value)
            }
            val following = tokens.getOrNull(i)
            if (following != null && following !in setOf("(", ")", "or", "and", "||", "&&")) when (w) {
                "host" -> { i++; return host(following.lowercase()) }
                "port" -> following.toIntOrNull()?.let { n -> i++; return { p, _ -> p.srcPort == n || p.dstPort == n } }
                "app" -> { i++; return { p, c -> p.flow?.uid?.takeIf { it >= 0 }?.let { c.app(it) }?.contains(following, true) == true } }
            }
            return word(w)
        }

        private fun host(address: String): (Packet, FilterContext) -> Boolean = { p, c ->
            val all = c.sameDevice(address) + address
            p.src in all || p.dst in all || p.srcMac in all || p.dstMac in all
        }

        private fun compare(field: String, op: String, value: String): (Packet, FilterContext) -> Boolean {
            val v = value.lowercase()
            val n = value.toLongOrNull()
            fun number() = n ?: throw IllegalArgumentException("$field needs a number")
            fun numbers(get: (Packet) -> List<Int>): (Packet, FilterContext) -> Boolean {
                val x = number()
                // != means none of them is, the way it reads
                return { p, _ -> get(p).let { all -> if (op == "!=") all.none { it.toLong() == x } else all.any { holds(it.toLong(), op, x) } } }
            }
            fun addresses(get: (Packet) -> List<String?>): (Packet, FilterContext) -> Boolean = { p, _ ->
                val all = get(p)
                when (op) { "==" -> all.any { it == v }; "!=" -> all.none { it == v }; "contains" -> all.any { it != null && v in it }; else -> false }
            }
            return when (field) {
                "ip.addr", "ipv6.addr" -> addresses { listOf(it.src, it.dst) }
                "ip.src", "ipv6.src" -> addresses { listOf(it.src) }
                "ip.dst", "ipv6.dst" -> addresses { listOf(it.dst) }
                "eth.addr" -> addresses { listOf(it.srcMac, it.dstMac) }
                "eth.src" -> addresses { listOf(it.srcMac) }
                "eth.dst" -> addresses { listOf(it.dstMac) }
                "port" -> numbers { listOf(it.srcPort, it.dstPort) }
                "tcp.port", "udp.port" -> numbers { if (it.transport.equals(field.substring(0, 3), true)) listOf(it.srcPort, it.dstPort) else emptyList() }.let { f ->
                    { p, c -> p.transport.equals(field.substring(0, 3), true) && f(p, c) }
                }
                "frame.len", "length" -> numbers { listOf(it.length) }
                "frame.number" -> numbers { listOf(it.number) }
                else -> throw IllegalArgumentException("Unknown field $field")
            }
        }

        private fun holds(a: Long, op: String, b: Long) = when (op) { "==" -> a == b; ">" -> a > b; "<" -> a < b; ">=" -> a >= b; "<=" -> a <= b; else -> false }

        private fun word(w: String): (Packet, FilterContext) -> Boolean = when {
            w == "problems" -> { p, _ -> p.problem != null }
            w == "broadcast" || w == "multicast" -> { p, _ -> p.broadcast }
            w == "web" -> { p, _ -> p.protocol in setOf("TLS", "HTTP", "QUIC") || p.transport != null && (p.srcPort in WEB || p.dstPort in WEB) }
            w == "tcp" || w == "udp" -> { p, _ -> p.transport.equals(w, true) }
            w == "ip" || w == "ipv4" -> { p, _ -> '.' in p.src && p.protocol != "ARP" }
            w == "ipv6" -> { p, _ -> ':' in p.src && p.src != p.srcMac }
            w == "icmp" -> { p, _ -> p.protocol.startsWith("ICMP") }
            w in PROTOCOLS -> { p, _ -> p.protocol.equals(w, true) }
            IPV4.matches(w) || w.count { it == ':' } >= 2 -> host(w)
            else -> { p, c ->
                p.info.contains(w, true) || p.src.contains(w, true) || p.dst.contains(w, true) || p.protocol.equals(w, true) ||
                    c.name(p.src)?.contains(w, true) == true || c.name(p.dst)?.contains(w, true) == true ||
                    p.flow?.uid?.takeIf { it >= 0 }?.let { c.app(it) }?.contains(w, true) == true
            }
        }
    }

    companion object {
        private val OPERATORS = setOf("==", "!=", ">", "<", ">=", "<=", "contains")
        private val PROTOCOLS = setOf("arp", "dns", "mdns", "llmnr", "tls", "http", "quic", "dhcp", "ntp", "ssdp", "igmp", "icmpv6", "stun", "wireguard", "netbios", "eapol", "lldp", "gre", "esp")
        private val WEB = setOf(80, 443, 8080, 8443)
        private val IPV4 = Regex("""\d+\.\d+\.\d+\.\d+""")
        private val TOKEN = Regex(""""[^"]*"|==|!=|>=|<=|\|\||&&|[()<>!]|[^\s()<>=!&|"]+""")

        val EVERYTHING = CaptureFilter { _, _ -> true }

        /** Throws IllegalArgumentException, with what is wrong as its message. */
        fun parse(text: String): CaptureFilter {
            val tokens = TOKEN.findAll(text).map { it.value.trim('"') }.filter { it.isNotEmpty() }.toList()
            return if (tokens.isEmpty()) EVERYTHING else CaptureFilter(Parser(tokens).whole())
        }
    }
}
