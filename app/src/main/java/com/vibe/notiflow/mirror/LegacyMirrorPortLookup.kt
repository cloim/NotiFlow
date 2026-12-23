package com.vibe.notiflow.mirror

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Android 12~13용 일회성 탐색. 실시간 갱신 콜백이 없어 요청마다 새로 탐색한다.
 * 해석된 주소가 요청한 Wi-Fi 주소를 가진 네트워크의 자기 주소(IPv4, IPv6)인 서비스만 후보로 삼고, 후보 포트마다 자기 주소로 TCP 연결해
 * 열려 있는 포트만 인정한다. 같은 요청 안에서 한 번 더 해석해 값이 같을 때만 돌려준다.
 * 무선 디버깅을 끈 직후 mDNS에 남은 오래된 항목은 TCP 연결이 실패해 걸러진다.
 */
@Suppress("DEPRECATION")
internal class LegacyMirrorPortLookup(private val context: Context) : MirrorPortSource {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    override suspend fun find(expected: Inet4Address): Int? = withContext(Dispatchers.Main.immediate) {
        // 요청한 주소를 가진 Wi-Fi 네트워크의 자기 주소 전체(IPv4, IPv6)를 모은다. 해석 결과의 주소 종류가 달라질 수 있다.
        val own = connectivity.allNetworks.mapNotNull { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            val addresses = connectivity.getLinkProperties(network)?.linkAddresses?.map { it.address }
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                addresses?.contains(expected) == true) addresses.toSet() else null
        }.singleOrNull() ?: return@withContext null

        val candidates = linkedMapOf<String, Int>()
        val pending = ArrayDeque<NsdServiceInfo>()
        val seen = mutableSetOf<String>()
        val settled = CompletableDeferred<Unit>()
        var resolving = false
        var finished = false
        val settle = Runnable { settled.complete(Unit) }

        fun resolveNext() {
            if (finished || resolving) return
            val service = pending.removeFirstOrNull() ?: return
            resolving = true
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    handler.post { resolving = false; resolveNext() }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    handler.post {
                        resolving = false
                        if (!finished) {
                            if (info.host in own && info.port in 1..65535) {
                                candidates[info.serviceName] = info.port
                                handler.removeCallbacks(settle)
                                handler.postDelayed(settle, 350)
                            } else candidates.remove(info.serviceName)
                            resolveNext()
                        }
                    }
                }
            })
        }

        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) { handler.post { settled.complete(Unit) } }
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit

            override fun onServiceFound(service: NsdServiceInfo) {
                handler.post {
                    if (!finished && seen.add(service.serviceName)) {
                        pending.addLast(service)
                        resolveNext()
                    }
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                handler.post {
                    // 일회성 탐색에서는 사라진 서비스의 이전 해석값을 쓰지 않는다.
                    candidates.remove(service.serviceName)
                    seen.remove(service.serviceName)
                }
            }
        }
        val lock = context.applicationContext.getSystemService(WifiManager::class.java)
            .createMulticastLock("NotiFlowMirrorLookup")
        try {
            lock.acquire()
            nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, discovery)
            withTimeoutOrNull(3500) { settled.await() }
        } finally {
            finished = true
            handler.removeCallbacks(settle)
            runCatching { nsd.stopServiceDiscovery(discovery) }
            if (lock.isHeld) lock.release()
        }
        val snapshot = candidates.toMap()
        if (snapshot.isEmpty()) return@withContext null
        // 같은 요청 안의 신선도 확인: 자기 주소로 실제 연결되는 포트만 남긴다.
        val reachable = withContext(Dispatchers.IO) {
            snapshot.filter { (_, port) -> connectable(expected, port) }
        }
        val (name, port) = reachable.entries.singleOrNull() ?: return@withContext null
        // 연결되는 서비스를 한 번 더 해석해 주소와 포트가 그대로인지 확인한다.
        if (resolveAgain(name, own) == port) port else null
    }

    private fun connectable(address: Inet4Address, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(address, port), 800); true }
    } catch (_: Exception) {
        false
    }

    private suspend fun resolveAgain(name: String, own: Set<java.net.InetAddress>): Int? {
        val result = CompletableDeferred<Int?>()
        val service = NsdServiceInfo().apply { serviceName = name; serviceType = "_adb-tls-connect._tcp" }
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { result.complete(null) }
            override fun onServiceResolved(info: NsdServiceInfo) {
                result.complete(if (info.host in own && info.port in 1..65535) info.port else null)
            }
        })
        return withTimeoutOrNull(1500) { result.await() }
    }
}
