package com.vibe.notiflow

import com.vibe.notiflow.mirror.MirrorConfig
import com.vibe.notiflow.mirror.MirrorHttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorHttpServerTest {
    private val loopback = "127.0.0.1"
    private val fixtureCode = "0".repeat(48)
    private var server: MirrorHttpServer? = null
    private var givenPort: Int? = null
    private var active = true
    private var calls = 0
    private val client = OkHttpClient()

    private fun start(peer: String = loopback) {
        server = MirrorHttpServer(loopback, 0, MirrorConfig(peer, fixtureCode), { active }) {
            assertEquals("192.0.2.24", it.hostAddress)
            calls++
            givenPort
        }.also { it.start() }
    }

    @After fun stop() { server?.stop() }

    @Test fun returnsOnlyCurrentPortAndNeverCaches() {
        start()
        givenPort = 36823
        assertEquals(200 to "36823", fetch())
        givenPort = null
        assertEquals(503 to "", fetch())
        givenPort = 43893
        assertEquals(200 to "43893", fetch())
        assertEquals(3, calls)
    }

    @Test fun rejectsUnauthenticatedBrowserAndInvalidAddressBeforeDiscovery() {
        start()
        assertEquals(401, fetch(code = "bad").first)
        assertEquals(403, fetch(origin = "http://example.com").first)
        assertEquals(400, fetch(wifi = "999.0.0.1").first)
        assertEquals(404, fetch(path = "/api/rpc").first)
        active = false
        assertEquals(403, fetch().first)
        assertEquals(0, calls)
    }

    @Test fun rejectsDifferentPeerEvenWithCorrectCode() {
        start(peer = "127.0.0.2")
        assertEquals(403, fetch().first)
        assertEquals(0, calls)
    }

    @Test fun acceptsOnlyCanonicalTailscaleIpv4ForPairing() {
        assertTrue(MirrorConfig.validPc("100.64.0.1"))
        assertTrue(MirrorConfig.validPc("100.127.255.254"))
        assertFalse(MirrorConfig.validPc("100.128.0.1"))
        assertFalse(MirrorConfig.validPc("100.064.0.1"))
        assertFalse(MirrorConfig.validPc("example.com"))
    }

    private fun fetch(code: String = fixtureCode, origin: String? = null,
                      wifi: String = "192.0.2.24", path: String = "/mirror/port"): Pair<Int, String> {
        val request = Request.Builder().url("http://$loopback:${checkNotNull(server).listeningPort}$path")
            .header("Authorization", "Bearer $code").header("X-NotiFlow-Wifi", wifi)
        if (origin != null) request.header("Origin", origin)
        return client.newCall(request.build()).execute().use { response ->
            assertEquals("no-store", response.header("Cache-Control"))
            response.code to response.body?.string().orEmpty()
        }
    }
}
