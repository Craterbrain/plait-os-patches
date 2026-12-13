package app.plait.shares

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import java.net.Inet4Address

/** A file server announcing itself on the network (Windows with network discovery, Samba, Macs, most NASes). */
data class FoundServer(val name: String, val host: String, val port: Int, val protocol: Protocol)

/**
 * Finds file servers that announce "_smb._tcp" or "_nfs._tcp" over mDNS while [start]ed; [onChange] gets the list so far.
 * Servers that don't announce (Windows without discovery, some routers) are added by address.
 * Start, stop and result publication run on the main thread.
 */
class Discovery(context: Context, private val onChange: (List<FoundServer>) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private var lock: WifiManager.MulticastLock? = null
    private val found = LinkedHashMap<String, FoundServer>()
    private val executor = context.mainExecutor
    private val listeners = ArrayList<NsdManager.DiscoveryListener>()
    private val resolutions = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private val pending = linkedMapOf<String, Pair<NsdServiceInfo, Protocol>>()
    private var resolvingLegacy = false

    fun start() {
        if (listeners.isNotEmpty()) return
        lock = runCatching {
            wifi.createMulticastLock("plait-shares").apply { setReferenceCounted(false); acquire() }
        }.onFailure { Log.w(TAG, "multicast lock", it) }.getOrNull()
        listen("_smb._tcp", Protocol.SMB)
        listen("_nfs._tcp", Protocol.NFS)
        if (listeners.isEmpty()) stop()
    }

    private fun listen(type: String, protocol: Protocol) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = executor.execute {
                Log.w(TAG, "discovery failed $errorCode")
                listeners.remove(this)
                if (listeners.isEmpty()) stop()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = executor.execute {
                if (this in listeners) resolve(info, protocol)
            }
            override fun onServiceLost(info: NsdServiceInfo) = executor.execute {
                if (this in listeners) {
                    val key = "$protocol:${info.serviceName}"
                    pending.remove(key)
                    if (Build.VERSION.SDK_INT >= 34) {
                        resolutions.remove(key)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                    }
                    found.remove(key)
                    publish()
                }
            }
        }
        listeners += listener
        runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure {
                listeners.remove(listener)
                Log.w(TAG, "discovery failed", it)
            }
    }

    fun stop() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        pending.clear()
        found.clear()
        if (Build.VERSION.SDK_INT >= 34) {
            resolutions.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
            resolutions.clear()
        }
        lock?.let { runCatching { it.release() } }
        lock = null
    }

    private fun resolve(info: NsdServiceInfo, protocol: Protocol) {
        val key = "$protocol:${info.serviceName}"
        if (Build.VERSION.SDK_INT >= 34) {
            if (key in resolutions || key in found) return
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    resolutions.remove(key, this)
                }
                override fun onServiceUpdated(resolved: NsdServiceInfo) {
                    if (resolutions[key] !== this) return
                    add(resolved, protocol)
                    runCatching { nsd.unregisterServiceInfoCallback(this) }
                }
                override fun onServiceLost() {
                    if (resolutions[key] === this && found.remove(key) != null) publish()
                }
                override fun onServiceInfoCallbackUnregistered() {
                    resolutions.remove(key, this)
                }
            }
            resolutions[key] = callback
            runCatching { nsd.registerServiceInfoCallback(info, executor, callback) }
                .onFailure { resolutions.remove(key, callback) }
        } else {
            if (key in pending || key in found) return
            pending[key] = info to protocol
            resolveNext()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolvingLegacy) return
        while (pending.isNotEmpty()) {
            val (key, request) = pending.entries.first()
            val (info, protocol) = request
            resolvingLegacy = true
            try {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = finish(null)
                    override fun onServiceResolved(resolved: NsdServiceInfo) = finish(resolved)

                    private fun finish(resolved: NsdServiceInfo?) = executor.execute {
                        if (pending[key] === request) {
                            pending.remove(key)
                            if (resolved != null) add(resolved, protocol)
                        }
                        resolvingLegacy = false
                        resolveNext()
                    }
                })
                return
            } catch (e: RuntimeException) {
                pending.remove(key)
                resolvingLegacy = false
                Log.w(TAG, "resolution failed", e)
            }
        }
    }

    private fun add(info: NsdServiceInfo, protocol: Protocol) {
        val address = if (Build.VERSION.SDK_INT >= 34) {
            info.hostAddresses.firstOrNull { it is Inet4Address } ?: info.hostAddresses.firstOrNull()
        } else @Suppress("DEPRECATION") info.host
        val host = address?.hostAddress ?: return
        found["$protocol:${info.serviceName}"] = FoundServer(info.serviceName, host, info.port, protocol)
        publish()
    }

    private fun publish() = onChange(found.values.sortedBy { it.name.lowercase() })

    private companion object { const val TAG = "PlaitShares" }
}
