package com.vibe.notiflow.domain.action

import com.vibe.notiflow.domain.model.ActionResult
import com.vibe.notiflow.domain.model.NotificationEvent
import com.vibe.notiflow.domain.model.SharedContent
import com.vibe.notiflow.push.PushOutcome
import com.vibe.notiflow.push.RelayException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

data class PushMessage(val title: String, val body: String, val data: Map<String, String>)

/** Sends the matched content to the account's other NotiFlow devices through the relay. */
class PushAction(
    private val deviceId: () -> String,
    private val appLabel: (String) -> String?,
    private val send: suspend (from: String, targets: List<String>?, message: PushMessage) -> PushOutcome
) : EventAction {
    override val type = TYPE

    override suspend fun execute(event: NotificationEvent, config: JsonObject): ActionResult {
        // A received push never goes out again, so two devices cannot bounce one forever.
        if (event.source == "push") return ActionResult(false, "다른 기기에서 받은 푸시는 다시 보내지 않아요")
        val targets = config["targets"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.ifEmpty { null }
        return try {
            val outcome = send(deviceId(), targets, message(event, appLabel))
            when {
                outcome.sent > 0 && outcome.failed == 0 -> ActionResult(true, "다른 기기 ${outcome.sent}대에 보냈어요")
                outcome.sent > 0 -> ActionResult(true, "${outcome.sent}대에 보내고 ${outcome.failed}대는 실패했어요")
                else -> ActionResult(false, "받을 기기에 보내지 못했어요", retryable = true)
            }
        } catch (error: RelayException) {
            ActionResult(false, error.message ?: "푸시를 보내지 못했어요", retryable = error.retryable)
        }
    }

    companion object {
        const val TYPE = "notiflow.push"
        private const val TITLE = 200
        private const val BODY = 2000

        fun message(event: NotificationEvent, appLabel: (String) -> String?): PushMessage {
            val app = if (event.source == "notification") appLabel(event.packageName) ?: event.packageName else ""
            val files = event.attachments.size
            val text = event.text?.trim().orEmpty().ifEmpty {
                if (files > 0) "파일 ${files}개: ${event.attachments.joinToString(", ") { it.name }}" else ""
            }
            val title = event.title?.trim().orEmpty().ifEmpty {
                when (event.source) {
                    "share" -> "공유한 콘텐츠"
                    else -> app.ifBlank { "새 알림" }
                }
            }
            val data = buildMap {
                put("source", event.source)
                if (event.source == "notification") {
                    put("packageName", event.packageName)
                    if (app.isNotBlank()) put("appName", app.take(100))
                }
                SharedContent.url(event)?.takeIf { it.length <= 500 }?.let { put("url", it) }
                event.mimeType?.takeIf { it.length <= 100 }?.let { put("mimeType", it) }
            }
            return PushMessage(title.take(TITLE), text.take(BODY), data)
        }
    }
}
