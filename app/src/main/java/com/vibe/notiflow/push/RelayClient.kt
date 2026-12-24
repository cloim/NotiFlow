package com.vibe.notiflow.push

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class RelayException(message: String, val retryable: Boolean) : Exception(message)

data class PushOutcome(val sent: Int, val failed: Int, val removed: Int)

/** Talks to the NotiFlow push relay (Cloudflare Worker) with the signed-in user's Firebase ID token. */
class RelayClient(
    private val baseUrl: String,
    private val idToken: suspend () -> String?,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()
) {
    val configured: Boolean get() = baseUrl.startsWith("https://")

    suspend fun register(deviceId: String, name: String, fcmToken: String, appVersion: String) {
        request("PUT", "v1/devices/$deviceId", JSONObject()
            .put("name", name).put("token", fcmToken).put("appVersion", appVersion))
    }

    suspend fun listDevices(): JSONArray = request("GET", "v1/devices").optJSONArray("devices") ?: JSONArray()

    suspend fun deleteDevice(deviceId: String) {
        request("DELETE", "v1/devices/$deviceId")
    }

    suspend fun push(from: String, targets: List<String>?, title: String, body: String, data: Map<String, String>): PushOutcome {
        val input = JSONObject().put("from", from).put("title", title).put("body", body)
            .put("data", JSONObject(data))
        if (targets != null) input.put("targets", JSONArray(targets))
        val result = request("POST", "v1/push", input)
        return PushOutcome(result.optInt("sent"), result.optInt("failed"), result.optInt("removed"))
    }

    private suspend fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        if (!configured) throw RelayException("푸시 중계 서버가 설정되지 않은 빌드예요", retryable = false)
        val token = idToken() ?: throw RelayException("Google 계정으로 로그인해 주세요", retryable = false)
        val url = baseUrl.trimEnd('/').plus("/").toHttpUrl().resolve(path)
            ?: throw RelayException("푸시 중계 서버 주소를 확인해 주세요", retryable = false)
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
            .build()
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val json = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
                    if (!response.isSuccessful) {
                        throw RelayException(
                            json.optString("error").ifBlank { "푸시 중계 서버가 HTTP ${response.code}로 응답했어요" },
                            retryable = response.code >= 500 || response.code == 429
                        )
                    }
                    json
                }
            } catch (error: IOException) {
                throw RelayException("네트워크 연결을 확인해 주세요", retryable = true)
            }
        }
    }
}
