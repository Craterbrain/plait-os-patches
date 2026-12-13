package app.plait.shield.vpn

import app.plait.shield.Broker
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import org.json.JSONObject

/**
 * PlaitOS's system tunnels: Tailscale and WireGuard run by the system (the plait-tunnels daemon), not as an Android
 * VPN, so both run at once, beside Wi-Fi/mobile data and any VPN app. Each carries only its own networks (the
 * tailnet, a tunnel's AllowedIPs). Everything goes through Plait Broker's `plait-tunnels` command.
 */
object Tunnels {
    /** Tailscale's backend state names (ipn.State). */
    enum class TsState { NoState, InUseOtherUser, NeedsLogin, NeedsMachineAuth, Stopped, Starting, Running }

    data class Peer(val id: String, val name: String, val ip: String?, val os: String, val online: Boolean)

    data class Tailscale(
        val wanted: Boolean = false,                 // tailscaled is meant to run
        val running: Boolean = false,                // tailscaled is running
        val state: TsState = TsState.NoState,
        val authUrl: String? = null,
        val tailnet: String? = null,
        val user: String? = null,
        val selfName: String? = null,
        val selfIp: String? = null,
        val peers: List<Peer> = emptyList(),
        val error: String? = null,
    ) {
        val connected get() = running && state == TsState.Running
    }

    data class WgTunnel(
        val name: String, val wanted: Boolean, val up: Boolean, val rx: Long, val tx: Long, val handshakeMillis: Long,
        val error: String?, val full: Boolean,
    )

    data class Status(
        val available: Boolean = true,
        val tailscale: Tailscale = Tailscale(),
        val wireguard: List<WgTunnel> = emptyList(),
        val error: String? = null,
    )

    fun status(): Status {
        val r = Broker.run("plait-tunnels", "status")
        if (!r.ok) return Status(available = !r.err.contains("no tunnel daemon"), error = r.err.removePrefix("plait-tunnels: "))
        val o = runCatching { JSONObject(r.out) }.getOrElse { return Status(error = "unreadable status") }
        val desired = o.optJSONObject("desired")
        val daemon = o.optJSONObject("daemon")
        val wantedWg = desired?.optJSONArray("wireguard")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val wgStatus = daemon?.optJSONObject("wireguard")
        val names = o.optJSONArray("tunnels")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val wg = names.map { n ->
            val s = wgStatus?.optJSONObject(n)
            WgTunnel(
                name = n, wanted = n in wantedWg, up = s?.optBoolean("up") == true,
                rx = s?.optLong("rx") ?: 0, tx = s?.optLong("tx") ?: 0, handshakeMillis = s?.optLong("handshake") ?: 0,
                error = s?.optString("error")?.takeIf { it.isNotEmpty() },
                full = s?.optBoolean("full") == true,
            )
        }
        val tsDaemon = daemon?.optJSONObject("tailscale")
        var ts = Tailscale(
            wanted = desired?.optBoolean("tailscale") == true,
            running = tsDaemon?.optBoolean("running") == true,
            error = tsDaemon?.optString("error")?.takeIf { it.isNotEmpty() },
        )
        o.optJSONObject("tailscale")?.let { s -> ts = parseTailscale(ts, s) }
        return Status(tailscale = ts, wireguard = wg)
    }

    private fun parseTailscale(base: Tailscale, s: JSONObject): Tailscale {
        val self = s.optJSONObject("Self")
        val users = s.optJSONObject("User")
        val user = self?.optLong("UserID")?.let { users?.optJSONObject(it.toString())?.optString("LoginName") }
        val peers = s.optJSONObject("Peer")?.let { map ->
            map.keys().asSequence().map { k ->
                val p = map.getJSONObject(k)
                Peer(p.optString("ID"), p.optString("HostName"), p.optJSONArray("TailscaleIPs")?.optString(0),
                    p.optString("OS"), p.optBoolean("Online"))
            }.sortedWith(compareByDescending<Peer> { it.online }.thenBy { it.name.lowercase() }).toList()
        }.orEmpty()
        return base.copy(
            state = TsState.entries.firstOrNull { it.name == s.optString("BackendState") } ?: TsState.NoState,
            authUrl = s.optString("AuthURL").takeIf { it.isNotEmpty() },
            tailnet = s.optJSONObject("CurrentTailnet")?.optString("Name")?.takeIf { it.isNotEmpty() },
            user = user?.takeIf { it.isNotEmpty() },
            selfName = self?.optString("HostName"),
            selfIp = self?.optJSONArray("TailscaleIPs")?.optString(0),
            peers = peers,
        )
    }

    private fun check(r: Broker.Result): String? =
        if (r.ok) null else r.err.ifEmpty { r.out }.removePrefix("plait-tunnels: ").trim().ifEmpty { "failed" }

    /**
     * Starts tailscaled and asks it to connect; when it needs a sign-in, its login URL shows up in [status].
     * Subnet routes are accepted: reaching the networks behind your devices is what split routing is for.
     */
    fun tailscaleOn(): String? {
        check(Broker.run("plait-tunnels", "tailscale", "on"))?.let { return it }
        repeat(10) {
            val r = Broker.run("plait-tunnels", "tailscale", "up", "--accept-routes", "--timeout=4s")
            val said = r.out + r.err
            // connected, or waiting for the sign-in (the URL), or still starting up: all fine
            if (r.ok || said.contains("login.tailscale") || said.contains("timeout")) return null
            Thread.sleep(1_000)                     // tailscaled is still starting: its socket is not there yet
        }
        return "Tailscale did not start"
    }

    fun tailscaleOff(): String? = check(Broker.run("plait-tunnels", "tailscale", "off"))

    fun tailscaleLogout(): String? {
        check(Broker.run("plait-tunnels", "tailscale", "logout"))?.let { return it }
        return tailscaleOff()
    }

    fun wgUp(name: String) = check(Broker.run("plait-tunnels", "wg", "up", name))
    fun wgDown(name: String) = check(Broker.run("plait-tunnels", "wg", "down", name))
    fun wgGet(name: String): String? = Broker.run("plait-tunnels", "wg", "get", name).takeIf { it.ok }?.out
    fun wgDelete(name: String) = check(Broker.run("plait-tunnels", "wg", "delete", name))

    /** Checks the name and the config, then saves it; returns an error to show, or null. */
    fun wgSave(name: String, text: String, replacing: String?, existing: List<String>): String? {
        if (Tunnel.isNameInvalid(name)) return "Names are up to 15 letters, digits and _ = + . -"
        if (name != replacing && name in existing) return "A tunnel named $name already exists"
        val config = try {
            Config.parse(text.byteInputStream())
        } catch (e: Exception) {
            return "Not a WireGuard config: ${e.message ?: e.javaClass.simpleName}"
        }
        val r = Broker.run("plait-tunnels", "wg", "put", name, stdin = { it.write(config.toWgQuickString().toByteArray()) })
        check(r)?.let { return it }
        if (replacing != null && replacing != name) {
            val wasUp = wgDelete(replacing) == null
            if (wasUp) Unit
        }
        return null
    }

    /** A tunnel name from a file name: "home office.conf" → "home_office". */
    fun suggestName(fileName: String?): String =
        (fileName ?: "tunnel").substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_=+.-]"), "_").take(Tunnel.NAME_MAX_LENGTH)
            .ifEmpty { "tunnel" }
}
