package com.vibe.notiflow.mirror

import fi.iki.elonen.NanoHTTPD
import java.net.Inet4Address
import java.security.MessageDigest

internal class MirrorHttpServer(
    host: String,
    port: Int,
    private val config: MirrorConfig,
    private val active: () -> Boolean,
    private val lookup: (Inet4Address) -> Int?
) : NanoHTTPD(host, port) {
    override fun serve(session: IHTTPSession): Response {
        if (session.uri != "/mirror/port") return respond(Response.Status.NOT_FOUND)
        if (session.method != Method.GET) return respond(Response.Status.METHOD_NOT_ALLOWED)
        if (session.headers["host"] != "$hostname:$listeningPort" || session.headers.containsKey("origin") ||
            session.headers.containsKey("transfer-encoding") ||
            session.headers["content-length"]?.let { it != "0" } == true ||
            session.remoteIpAddress != config.pc || !active()
        ) return respond(Response.Status.FORBIDDEN)
        val presented = session.headers["authorization"].orEmpty()
        if (!MessageDigest.isEqual(presented.toByteArray(), "Bearer ${config.code}".toByteArray())) {
            return respond(Response.Status.UNAUTHORIZED)
        }
        val wifi = MirrorConfig.address(session.headers["x-notiflow-wifi"].orEmpty())
            ?: return respond(Response.Status.BAD_REQUEST)
        val port = lookup(wifi)
        return if (port != null && port in 1..65535 && active()) respond(Response.Status.OK, port.toString())
        else respond(Response.Status.SERVICE_UNAVAILABLE)
    }

    private fun respond(status: Response.Status, value: String = "") =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", value).apply {
            closeConnection(true)
            addHeader("Cache-Control", "no-store")
            addHeader("X-Content-Type-Options", "nosniff")
        }
}
