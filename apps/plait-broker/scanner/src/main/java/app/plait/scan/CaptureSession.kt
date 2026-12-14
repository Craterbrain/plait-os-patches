package app.plait.scan

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

/** A network to capture on: its Linux name, and what a person calls it. */
data class CaptureInterface(val name: String, val label: String)

/** One capture, running or finished: its packets in order, their bytes in [file]. */
class Capture(val file: File, val title: String, val live: Boolean) : FilterContext {
    /** How many packets there are; grows a few times a second while it runs, so pages that read it follow along. */
    var count by mutableIntStateOf(0); private set
    var bytes by mutableLongStateOf(0L); private set
    var running by mutableStateOf(true); private set
    /** Why it ended, when that was not the user. */
    var error by mutableStateOf<String?>(null); private set
    /** Grows when the apps or names behind the packets become known. */
    var known by mutableIntStateOf(0); private set
    var saved by mutableStateOf(!live)
    @Volatile var labels: ((Int) -> String)? = null

    private val packets = ArrayList<Packet>()
    private val flowList = ArrayList<Flow>()
    private val flowByKey = HashMap<List<Any>, Flow>() // only its reader thread uses this one
    private val learned = ConcurrentHashMap<String, String>()
    private val appNames = ConcurrentHashMap<Int, String>()
    private var writer: PcapWriter? = null
    private var out: OutputStream? = null
    private var total = 0L
    private var written = 0L

    /** The device names of the last network scan, rebuilt when there is a newer one. */
    private class Devices(val hosts: List<Host>) {
        val byAddress = HashMap<String, Host>().apply {
            hosts.forEach { h -> (h.ipv6 + listOfNotNull(h.ip, h.mac?.lowercase())).forEach { put(it, h) } }
        }
    }
    @Volatile private var devices = Devices(emptyList())
    private fun devices(): Devices {
        val now = LastScan.hosts
        return devices.takeIf { it.hosts === now } ?: Devices(now).also { devices = it }
    }

    val mine: Set<String> = if (live) ownAddresses() else emptySet()

    fun packet(i: Int): Packet = synchronized(packets) { packets[i] }
    fun flows(): List<Flow> = synchronized(flowList) { flowList.toList() }
    internal fun hasUnownedFlows(): Boolean = synchronized(flowList) { flowList.any { it.uid < 0 } }
    val startMicros get() = if (count > 0) packet(0).micros else 0L

    /** The device on the local network that has this address, if the last scan found it. */
    fun device(address: String): Host? = devices().byAddress[address]

    override fun name(address: String): String? {
        if (address in mine) return "This phone"
        device(address)?.let { h ->
            val n = h.identity?.name?.takeIf { it.isNotBlank() } ?: h.name?.substringBefore('.')
            if (h.self) return "This phone"
            if (n != null) return n
            if (h.gateway) return "Router"
        }
        return learned[address] ?: GROUPS[address]
    }

    override fun app(uid: Int): String? = if (uid < 0) null else appNames.getOrPut(uid) { labels?.invoke(uid) ?: return null }

    override fun sameDevice(address: String): Set<String> {
        if (address in mine) return mine
        val h = device(address) ?: return emptySet()
        return (h.ipv6 + listOfNotNull(h.ip, h.mac?.lowercase())).toSet()
    }

    /** What a packet's bytes say, layer by layer. Null if they cannot be read back. */
    fun bytes(p: Packet): ByteArray? = try {
        RandomAccessFile(file, "r").use { f -> f.seek(p.offset); ByteArray(p.stored).also { f.readFully(it) } }
    } catch (e: java.io.IOException) { null }

    /** Both directions of a connection as the apps saw them: who sent it (true: side a) and what. [limit] bytes in all. */
    fun conversation(flow: Flow, limit: Int = 128 * 1024): List<Pair<Boolean, ByteArray>> {
        val result = ArrayList<Pair<Boolean, ByteArray>>()
        val next = LongArray(2) { -1 }
        val early = List(2) { java.util.TreeMap<Long, ByteArray>() }
        var size = 0
        fun add(fromA: Boolean, data: ByteArray) {
            if (data.isEmpty()) return
            size += data.size
            val last = result.lastOrNull()
            if (flow.transport == "TCP" && last != null && last.first == fromA) result[result.lastIndex] = fromA to (last.second + data)
            else result += fromA to data
        }
        val n = count
        for (i in 0 until n) {
            val p = packet(i)
            if (p.flow !== flow) continue
            val b = bytes(p) ?: continue
            val d = Dissection(b, p.link)
            val fromA = d.src == flow.a && d.srcPort == flow.aPort
            val data = if (d.payload.isEmpty()) ByteArray(0) else b.copyOfRange(d.payload.first, d.payload.last + 1)
            if (flow.transport != "TCP") add(fromA, data)
            else {
                val side = if (fromA) 0 else 1
                if (d.flags and Dissection.SYN != 0) { next[side] = (d.seq + 1) and 0xffffffffL; continue }
                if (data.isEmpty()) continue
                if (next[side] < 0) next[side] = d.seq
                early[side][d.seq] = data
                // what comes next in order, from this packet or one that was early; a gap waits until the end
                while (true) {
                    val e = early[side].entries.firstOrNull { (it.key - next[side]).toInt() <= 0 } ?: break
                    early[side].remove(e.key)
                    val skip = (next[side] - e.key).toInt()
                    if (skip < e.value.size) {
                        add(fromA, e.value.copyOfRange(skip, e.value.size))
                        next[side] = (e.key + e.value.size) and 0xffffffffL
                    }
                }
            }
            if (size >= limit) return result
        }
        // packets the capture missed leave a gap: the rest still follows it
        early.forEachIndexed { side, rest -> rest.values.forEach { if (size < limit) add(side == 0, it) } }
        return result
    }

    internal fun read(input: InputStream, maxBytes: Long, maxPackets: Int) {
        val reader = PcapReader(input)
        while (true) {
            val raw = reader.next() ?: return
            ingest(raw)
            if (written >= maxBytes || packets.size >= maxPackets) {
                error = "Stopped at ${"%,d".format(packets.size)} packets, as much as one capture holds"
                return
            }
        }
    }

    private fun ingest(raw: RawPacket) {
        val offset = synchronized(this) {
            val w = writer ?: run {
                val o = BufferedOutputStream(FileOutputStream(file), 256 * 1024).also { out = it }
                PcapWriter(o, raw.link).also { writer = it }
            }
            w.packet(raw)
        }
        written += raw.data.size + 16
        val d = Dissection(raw.data, raw.link)
        d.names.forEach { (address, name) -> learned[address] = name.trimEnd('.') }
        var problem = d.problem
        val flow = d.transport?.let { t ->
            val a = listOf<Any>(t, d.src, d.srcPort, d.dst, d.dstPort)
            // The reply direction's key is built only when the sender's direction is not known yet
            flowByKey[a] ?: flowByKey[listOf<Any>(t, d.dst, d.dstPort, d.src, d.srcPort)] ?: Flow(t, d.src, d.srcPort, d.dst, d.dstPort).also { f ->
                flowByKey[a] = f
                synchronized(flowList) { flowList += f }
            }
        }
        if (flow != null) {
            if (flow.transport == "TCP" && flow.repeats(d.src == flow.a && d.srcPort == flow.aPort, d.seq, d.payloadLength, d.flags) && problem == null) problem = "Sent again"
            flow.packets++
            flow.bytes += raw.length
            flow.lastMicros = raw.micros
            if (problem != null) flow.problems++
            if (d.protocol != flow.transport) flow.protocol = d.protocol
        }
        total += raw.length
        val p = Packet(packets.size + 1, raw.micros, raw.length, raw.data.size, offset, raw.link, d.protocol, d.transport,
            d.src, d.srcPort, d.dst, d.dstPort, d.srcMac, d.dstMac, d.info, problem, flow)
        synchronized(packets) { packets += p }
    }

    /** Lets the pages see what has arrived, with its bytes readable. */
    internal fun publish() {
        val n = synchronized(packets) { packets.size }
        if (n == count) return
        synchronized(this) { out?.flush() }
        count = n
        bytes = total
    }

    internal fun finish(why: String?) {
        synchronized(this) { runCatching { out?.close() }; out = null }
        publish()
        if (why != null && error == null) error = why
        running = false
    }

    /** Puts an app to each connection that has none yet, from the kernel's socket tables. */
    internal fun owners(conns: List<Conn>) {
        val exact = HashMap<List<Any>, Int>()
        val udp = HashMap<Int, Int>()
        conns.filter { !it.finished }.forEach { c ->
            if (c.remotePort != 0) exact[listOf(c.proto, c.localPort, c.remoteIp, c.remotePort)] = c.uid
            if (c.proto == "UDP") udp[c.localPort] = c.uid
        }
        var found = false
        flows().filter { it.uid < 0 }.forEach { f ->
            val uid = exact[listOf(f.transport, f.aPort, f.b, f.bPort)] ?: exact[listOf(f.transport, f.bPort, f.a, f.aPort)]
                ?: if (f.transport != "UDP") null else if (f.a in mine) udp[f.aPort] else if (f.b in mine) udp[f.bPort] else null
            if (uid != null) { f.uid = uid; found = true }
        }
        if (found) known++
    }

    private companion object {
        val GROUPS = mapOf("224.0.0.251" to "mDNS, everyone", "ff02::fb" to "mDNS, everyone", "239.255.255.250" to "SSDP, everyone", "255.255.255.255" to "Everyone",
            "ff:ff:ff:ff:ff:ff" to "Everyone", "ff02::1" to "Everyone", "ff02::2" to "All routers", "224.0.0.1" to "Everyone", "224.0.0.252" to "LLMNR, everyone", "ff02::1:3" to "LLMNR, everyone")

        fun ownAddresses(): Set<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.filter { !it.isLoopbackAddress }.map { a ->
                val b = a.address
                if (b.size == 4) a.hostAddress!! else Dissection.ip6Text(IntArray(8) { (b[it * 2].toInt() and 0xff shl 8) or (b[it * 2 + 1].toInt() and 0xff) })
            }.toSet()
        }.getOrDefault(emptySet())
    }
}

/** The capture there is. It outlives the pages, so it goes on while another app (or another page) is used. */
object CaptureSession {
    const val MAX_PACKETS = 100_000
    private const val MAX_BYTES = 200L shl 20

    var current by mutableStateOf<Capture?>(null); private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val liveWriter = Mutex()
    private var liveRun: LiveRun? = null

    private class LiveRun(val capture: Capture) {
        @Volatile var stopping = false
            private set
        private var process: Process? = null

        @Synchronized fun attach(p: Process): Boolean {
            if (stopping) return false
            process = p
            return true
        }

        @Synchronized fun stop(): Process? {
            stopping = true
            return process.also { process = null }
        }

        @Synchronized fun detach() {
            process = null
        }
    }

    private fun lastFile(ctx: Context) = File(ctx.cacheDir, "capture.pcap")

    /** The packets of the last capture are still there after the app was closed. */
    fun hasLast(ctx: Context) = lastFile(ctx).length() > 24

    /** The networks this phone is on now, the one in use first. */
    fun interfaces(ctx: Context): List<CaptureInterface> {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val active = runCatching { cm.getLinkProperties(cm.activeNetwork)?.interfaceName }.getOrNull()
        val all = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && it.inetAddresses.hasMoreElements() }.map { it.name }
        }.getOrDefault(emptyList()).filter { it != "dummy0" }
        return (listOfNotNull(active) + all).distinct().map { CaptureInterface(it, label(it)) }
    }

    private fun label(name: String) = when {
        name.startsWith("tailscale") -> "Tailscale"
        name.startsWith("wg") -> "WireGuard"
        name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("ipsec") -> "VPN"
        name.startsWith("wlan") -> "Wi-Fi"
        name.startsWith("v4-") -> "Mobile data, IPv4"
        name.startsWith("rmnet") || name.startsWith("ccmni") -> "Mobile data"
        name.startsWith("swlan") || name.startsWith("ap") -> "Hotspot"
        name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("ncm") -> "USB"
        name.startsWith("eth") -> "Ethernet"
        name.startsWith("bt-pan") -> "Bluetooth"
        else -> name
    }

    /** Starts a capture; [ended] is called when it is over, whoever ended it. */
    fun start(ctx: Context, on: CaptureInterface, ended: () -> Unit) {
        stop()
        val c = Capture(lastFile(ctx), on.label, live = true)
        val run = LiveRun(c)
        liveRun = run
        current = c
        val app = ctx.applicationContext
        scope.launch {
            liveWriter.withLock {
                var p: Process? = null
                val why = try {
                    if (!run.stopping) {
                        c.file.delete()
                        p = Broker.start("plait-capture", on.name)
                        if (run.attach(p)) {
                            p.inputStream.use { input ->
                                coroutineScope {
                                    val ticks = launch { while (isActive) { delay(250); c.publish() } }
                                    val apps = launch { nameApps(app, c) }
                                    try { c.read(input, MAX_BYTES, MAX_PACKETS) } finally { ticks.cancel(); apps.cancel() }
                                }
                            }
                        }
                    }
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: EOFException) {
                    val said = runCatching { p?.errorStream?.bufferedReader()?.use { it.readText() } }
                        .getOrNull()?.trim()?.removePrefix("plait-broker: ")
                    if (run.stopping) null else said?.takeIf { it.isNotEmpty() } ?: "The capture did not start"
                } catch (e: Exception) {
                    if (run.stopping) null else e.message ?: "The capture failed"
                } finally {
                    run.detach()
                    runCatching { p?.destroy() }
                }
                c.finish(why)
            }
            ended()
        }
    }

    fun stop() {
        val run = liveRun?.takeIf { it.capture === current && it.capture.running } ?: return
        val p = run.stop()
        if (p != null) scope.launch { runCatching { p.destroy() } }
    }

    /** Which app each connection belongs to, for as long as the broker lets us read that. */
    private suspend fun nameApps(ctx: Context, c: Capture) {
        var first = true
        while (true) {
            if (first || c.hasUnownedFlows()) {
                val r = runCatching { readConnections(withApps = first) }.getOrNull()
                if (r == null || r.error != null) return
                if (first) c.labels = Apps(ctx, r.owners)::label
                first = false
                c.owners(r.conns)
            }
            delay(3000)
        }
    }

    fun open(ctx: Context, title: String, input: () -> InputStream) {
        stop()
        val c = Capture(File(ctx.cacheDir, "opened.pcap").also { it.delete() }, title, live = false)
        current = c
        scope.launch {
            val why = try {
                input().use { stream ->
                    coroutineScope {
                        val ticks = launch { while (isActive) { delay(250); c.publish() } }
                        try { c.read(stream, MAX_BYTES, MAX_PACKETS) } finally { ticks.cancel() }
                    }
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "The file could not be read"
            }
            c.finish(why)
        }
    }

    fun openLast(ctx: Context) {
        val file = lastFile(ctx)
        open(ctx, "Last capture") { file.inputStream() }
    }

    fun close() {
        stop()
        current = null
    }
}
