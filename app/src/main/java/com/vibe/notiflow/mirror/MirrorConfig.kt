package com.vibe.notiflow.mirror

import com.vibe.notiflow.data.local.SecureStore
import com.vibe.notiflow.remote.TailscaleAddress
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.security.SecureRandom

internal data class MirrorConfig(val pc: String, val code: String) {
    companion object {
        private const val STORAGE_KEY = "mirror.pc.v1"
        private val ipv4 = Regex("(?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3}")
        private val accessCode = Regex("[a-f0-9]{48}")

        fun address(value: String): Inet4Address? {
            if (!ipv4.matches(value)) return null
            val octets = value.split('.').map(String::toInt)
            if (octets.any { it > 255 }) return null
            return InetAddress.getByAddress(octets.map(Int::toByte).toByteArray()) as Inet4Address
        }

        fun validPc(value: String): Boolean = address(value)?.address?.let(TailscaleAddress::isTailnetIpv4) == true

        fun load(store: SecureStore): MirrorConfig? = runCatching {
            val json = JSONObject(store.getSecret(STORAGE_KEY) ?: return null)
            val pc = json.getString("pc")
            val code = json.getString("code")
            if (validPc(pc) && accessCode.matches(code)) MirrorConfig(pc, code) else null
        }.getOrNull()

        fun pair(store: SecureStore, pc: String): MirrorConfig {
            require(validPc(pc))
            val bytes = ByteArray(24).also(SecureRandom()::nextBytes)
            val code = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
            store.putSecret(STORAGE_KEY, JSONObject().put("pc", pc).put("code", code).toString())
            return MirrorConfig(pc, code)
        }

        fun remove(store: SecureStore) = store.removeSecret(STORAGE_KEY)
    }
}
