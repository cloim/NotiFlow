package com.vibe.notiflow.mirror

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address

/** Starts a bounded DNS-SD request. No result is retained between PC requests. */
@RequiresApi(34)
internal class MirrorPortLookup(private val context: Context) : MirrorPortSource {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    override suspend fun find(expected: Inet4Address): Int? = withContext(Dispatchers.Main.immediate) {
        val network = connectivity.allNetworks.singleOrNull { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                connectivity.getLinkProperties(network)?.linkAddresses?.any { it.address == expected } == true
        } ?: return@withContext null
        val result = CompletableDeferred<Int?>()
        val services = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
        val ports = mutableMapOf<String, Int>()
        val publish = Runnable {
            val port = ports.values.toSet().singleOrNull()
            if (port != null && connectivity.getLinkProperties(network)?.linkAddresses?.any { it.address == expected } == true) {
                result.complete(port)
            }
        }
        fun reconsider() {
            handler.removeCallbacks(publish)
            if (ports.isNotEmpty()) handler.postDelayed(publish, 350)
        }
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) { result.complete(null) }
            override fun onStartDiscoveryFailed(type: String, error: Int) { result.complete(null) }
            override fun onStopDiscoveryFailed(type: String, error: Int) { result.complete(null) }

            override fun onServiceFound(service: NsdServiceInfo) {
                val name = service.serviceName
                if (result.isCompleted || service.network != network || name in services) return
                val callback = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        if (result.isCompleted || services[name] !== this) return
                        if (info.network == network && expected in info.hostAddresses && info.port in 1..65535) {
                            ports[name] = info.port
                        } else ports.remove(name)
                        reconsider()
                    }

                    override fun onServiceLost() {
                        if (services[name] !== this) return
                        ports.remove(name)
                        reconsider()
                    }

                    override fun onServiceInfoCallbackRegistrationFailed(error: Int) {
                        if (services[name] === this) services.remove(name)
                    }

                    override fun onServiceInfoCallbackUnregistered() = Unit
                }
                services[name] = callback
                nsd.registerServiceInfoCallback(service, context.mainExecutor, callback)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                ports.remove(service.serviceName)
                services.remove(service.serviceName)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
                reconsider()
            }
        }
        val lock = context.applicationContext.getSystemService(WifiManager::class.java)
            .createMulticastLock("NotiFlowMirrorLookup")
        try {
            lock.acquire()
            nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD,
                network, context.mainExecutor, discovery)
            withTimeoutOrNull(3500) { result.await() }
        } finally {
            result.complete(null)
            handler.removeCallbacks(publish)
            services.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
            services.clear()
            runCatching { nsd.stopServiceDiscovery(discovery) }
            if (lock.isHeld) lock.release()
        }
    }
}
