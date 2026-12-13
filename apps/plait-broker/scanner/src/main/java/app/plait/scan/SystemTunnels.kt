package app.plait.scan

import org.json.JSONObject

/**
 * PlaitOS's system tunnels (Tailscale and WireGuard, run by the system rather than as an Android VPN), read through the
 * broker's read-only "tunnel status". Android does not know about them, so ConnectivityManager shows no VPN even when
 * a WireGuard tunnel carries all of the phone's traffic.
 */
object SystemTunnels {
    data class WireGuard(val name: String, val full: Boolean, val handshakeMillis: Long)

    data class State(val wireguard: List<WireGuard>, val tailscale: Boolean) {
        val full get() = wireguard.firstOrNull { it.full }
        val any get() = tailscale || wireguard.isNotEmpty()
    }

    /** The tunnels that are up, or null when this phone has none or the broker does not say. */
    fun read(): State? {
        val r = runCatching { Broker.run("plait-tunnels", "status") }.getOrNull() ?: return null
        if (!r.ok) return null
        return parse(r.out)
    }

    fun parse(json: String): State? {
        val daemon = runCatching { JSONObject(json).optJSONObject("daemon") }.getOrNull() ?: return null
        val wg = daemon.optJSONObject("wireguard")
        val up = wg?.keys()?.asSequence()?.mapNotNull { name ->
            val t = wg.optJSONObject(name) ?: return@mapNotNull null
            if (!t.optBoolean("up")) return@mapNotNull null
            WireGuard(name, t.optBoolean("full"), t.optLong("handshake"))
        }?.sortedBy { it.name }?.toList().orEmpty()
        val ts = daemon.optJSONObject("tailscale")?.optBoolean("running") == true
        return State(up, ts)
    }

    /** One line for the network card: where traffic goes besides this network. */
    fun describe(s: State): String {
        val parts = mutableListOf<String>()
        s.full?.let { f ->
            val shake = if (f.handshakeMillis > 0) "" else " (not connected yet)"
            parts += "Internet through WireGuard ${f.name}$shake; this network stays local"
        }
        val split = s.wireguard.filter { !it.full }.map { it.name }
        if (split.isNotEmpty()) parts += "WireGuard ${split.joinToString()}: its networks only"
        if (s.tailscale) parts += "Tailscale: the tailnet"
        return parts.joinToString("\n")
    }
}
