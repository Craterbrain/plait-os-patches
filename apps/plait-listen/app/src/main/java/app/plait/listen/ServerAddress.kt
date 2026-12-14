package app.plait.listen

import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale

internal fun needsPlainHttpWarning(
    url: String,
    resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName,
): Boolean {
    val address = absBase(url) ?: return false
    if (address.scheme != "http") return false
    return !isLocalServerHost(address.host, resolve, namedLocal = true)
}

internal fun serverTransportAllowed(address: java.net.URI, resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName): Boolean =
    address.scheme == "https" || address.scheme == "http" && address.host?.let {
        isLocalServerHost(it, resolve, namedLocal = false)
    } == true

private fun isLocalServerHost(rawHost: String, resolve: (String) -> Array<InetAddress>, namedLocal: Boolean): Boolean {
    val host = rawHost.removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
    if (host == "localhost" || namedLocal && (host.endsWith(".local") || host.endsWith(".ts.net"))) return true
    val addresses = try {
        resolve(if (':' in host) host.substringBefore('%') else host)
    } catch (_: UnknownHostException) {
        return false
    } catch (_: SecurityException) {
        return false
    }
    // A hostname with mixed DNS answers may connect to a public address.
    return addresses.isNotEmpty() && addresses.all { it.isLocalServerAddress() }
}

private fun InetAddress.isLocalServerAddress(): Boolean {
    if (isLoopbackAddress || isLinkLocalAddress) return true
    val bytes = address
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    return when (bytes.size) {
        4 -> first == 10 || first == 172 && second in 16..31 || first == 192 && second == 168 ||
            first == 100 && second in 64..127
        16 -> (first and 0xfe) == 0xfc
        else -> false
    }
}
