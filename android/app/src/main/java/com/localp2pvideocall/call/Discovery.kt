package com.localp2pvideocall.call

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import java.net.Inet4Address

private const val TAG = "P2PDiscovery"
private const val SERVICE_TYPE = "_p2pvideo._tcp"

/**
 * Android NSD (mDNS / DNS-SD) wrapper.
 *  - Host: advertises "_p2pvideo._tcp" with its port and the room ID in a TXT record.
 *  - Client: browses for that service type and resolves each result to IP + port + room ID.
 *
 * Callbacks arrive on NSD's own thread; the caller moves them to its own thread.
 */
class Discovery(
    context: Context,
    private val onHostFound: (name: String, ip: String, port: Int, roomId: String) -> Unit,
    private val onHostLost: (name: String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    @Volatile private var registration: NsdManager.RegistrationListener? = null
    @Volatile private var discovery: NsdManager.DiscoveryListener? = null

    // NsdManager.resolveService() handles one request at a time (FAILURE_ALREADY_ACTIVE otherwise), so we queue.
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun register(port: Int, roomId: String, deviceName: String) {
        unregister()
        val info = NsdServiceInfo().apply {
            serviceName = "P2PVideo $deviceName"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("room", roomId)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Log.i(TAG, "Advertising as ${info.serviceName}")
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) =
                onError("Could not advertise this host on the network (NSD error $errorCode). Clients can still connect by IP.")
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        registration = listener
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun unregister() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
    }

    fun startDiscovery() {
        if (discovery != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discovery = null
                onError("Could not start searching for hosts (NSD error $errorCode). Enter the host IP instead.")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) = enqueueResolve(info)
            override fun onServiceLost(info: NsdServiceInfo) = onHostLost(info.serviceName)
        }
        discovery = listener
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stopDiscovery() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        synchronized(resolveQueue) { resolveQueue.clear() }
    }

    private fun enqueueResolve(info: NsdServiceInfo) {
        synchronized(resolveQueue) {
            resolveQueue.addLast(info)
            if (!resolving) resolveNext()
        }
    }

    // ponytail: resolveService is deprecated on API 34+ (registerServiceInfoCallback replaces it) but still
    // works on every version; one code path for minSdk 24..37 beats two.
    @Suppress("DEPRECATION")
    private fun resolveNext() { // caller holds the resolveQueue lock
        val next = resolveQueue.removeFirstOrNull()
        if (next == null || discovery == null) {
            resolving = false
            return
        }
        resolving = true
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Resolve failed for ${info.serviceName}: $errorCode")
                synchronized(resolveQueue) { resolveNext() }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val ip = ipv4Of(info)
                val room = info.attributes["room"]?.toString(Charsets.UTF_8).orEmpty()
                if (ip != null) onHostFound(info.serviceName, ip, info.port, room)
                synchronized(resolveQueue) { resolveNext() }
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun ipv4Of(info: NsdServiceInfo): String? {
        val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
        return (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress
    }
}
