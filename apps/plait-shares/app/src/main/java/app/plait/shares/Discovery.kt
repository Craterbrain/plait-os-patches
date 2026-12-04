package app.plait.shares

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.util.concurrent.Executors

/** A file server announcing itself on the network (Windows with network discovery, Samba, Macs, most NASes). */
data class FoundServer(val name: String, val host: String, val port: Int, val protocol: Protocol)

/**
 * Finds file servers that announce "_smb._tcp" or "_nfs._tcp" over mDNS while [start]ed; [onChange] gets the list so far.
 * Servers that don't announce (Windows without discovery, some routers) are added by address.
 */
class Discovery(context: Context, private val onChange: (List<FoundServer>) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private var lock: WifiManager.MulticastLock? = null
    private val found = LinkedHashMap<String, FoundServer>()
    private val executor = Executors.newSingleThreadExecutor()
    private val listeners = ArrayList<NsdManager.DiscoveryListener>()

    fun start() {
        if (listeners.isNotEmpty()) return
        lock = wifi.createMulticastLock("plait-shares").apply { setReferenceCounted(false); acquire() }
        listen("_smb._tcp", Protocol.SMB)
        listen("_nfs._tcp", Protocol.NFS)
    }

    private fun listen(type: String, protocol: Protocol) {
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { Log.w(TAG, "discovery failed $errorCode") }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = resolve(info, protocol)
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(found) { found.remove("$protocol:${info.serviceName}") }
                publish()
            }
        }
        listeners += l
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stop() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        lock?.let { runCatching { it.release() } }
        lock = null
    }

    private fun resolve(info: NsdServiceInfo, protocol: Protocol) {
        if (Build.VERSION.SDK_INT >= 34) {
            nsd.registerServiceInfoCallback(info, executor, object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                override fun onServiceUpdated(resolved: NsdServiceInfo) {
                    add(resolved, protocol)
                    runCatching { nsd.unregisterServiceInfoCallback(this) }
                }
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}
            })
        } else {
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(resolved: NsdServiceInfo) = add(resolved, protocol)
            })
        }
    }

    private fun add(info: NsdServiceInfo, protocol: Protocol) {
        val address = if (Build.VERSION.SDK_INT >= 34) {
            info.hostAddresses.firstOrNull { it is Inet4Address } ?: info.hostAddresses.firstOrNull()
        } else @Suppress("DEPRECATION") info.host
        val host = address?.hostAddress ?: return
        synchronized(found) { found["$protocol:${info.serviceName}"] = FoundServer(info.serviceName, host, info.port, protocol) }
        publish()
    }

    private fun publish() = onChange(synchronized(found) { found.values.sortedBy { it.name.lowercase() } })

    private companion object { const val TAG = "PlaitShares" }
}
