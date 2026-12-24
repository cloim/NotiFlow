package com.vibe.notiflow

import com.vibe.notiflow.di.ServiceLocator
import com.vibe.notiflow.domain.action.PushAction
import com.vibe.notiflow.domain.model.Rule
import com.vibe.notiflow.domain.repo.RuleRepository
import com.vibe.notiflow.domain.transfer.RuleTransfer
import com.vibe.notiflow.push.PushRegistration
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject

/** One validation and storage path for the WebView and the remote editor. */
class RuleManagement(
    private val repository: RuleRepository,
    private val push: PushControls = DefaultPushControls
) {
    suspend fun execute(method: String, args: JSONArray): JSONObject = when (method) {
        "listRules" -> JSONObject().put("rules", JSONArray().apply {
            repository.getAllRules().forEach { put(ruleJson(it)) }
        })
        "createRule", "updateRule" -> {
            val input = JSONObject(args.getString(0))
            val existing = if (method == "updateRule") {
                repository.getRuleById(input.getLong("id")) ?: error("규칙을 다시 불러와 주세요")
            } else null
            val rule = RuleInputFactory().build(input, existing)
            JSONObject().put("ruleId", repository.upsertRule(rule))
        }
        "setRuleEnabled" -> {
            val id = args.getLong(0)
            checkNotNull(repository.getRuleById(id)) { "규칙을 다시 불러와 주세요" }
            repository.updateEnabled(id, args.getBoolean(1))
            JSONObject()
        }
        "deleteRule" -> {
            repository.deleteRule(args.getLong(0))
            JSONObject()
        }
        "listLogs" -> JSONObject().put("logs", JSONArray(Json.encodeToString(
            repository.getRecentLogs(args.optInt(0, 200).coerceIn(1, 500))
        )))
        "exportRules" -> {
            val ids = args.optJSONArray(0) ?: JSONArray()
            RuleTransfer.exportRules(
                rules = repository.getAllRules(),
                selectedRuleIds = (0 until ids.length()).map { ids.getLong(it) }.toSet(),
                includeSecrets = args.optBoolean(1, false),
                tokenResolver = { push.secret(it) },
                nowMillis = System::currentTimeMillis
            )
        }
        "importRules" -> {
            val text = args.optString(0)
            require(text.length <= MAX_IMPORT_CHARS) { "규칙 파일은 1MB까지 가져올 수 있어요" }
            val file = runCatching { JSONObject(text) }.getOrElse { throw IllegalArgumentException("JSON 형식의 규칙 파일을 선택해 주세요") }
            val inputs = RuleTransfer.importRuleInputs(file)
            // Validate everything first so a bad rule imports nothing.
            val rules = inputs.mapIndexed { index, input ->
                try {
                    RuleInputFactory().build(input, null)
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("${index + 1}번째 규칙: ${error.message}")
                }
            }
            repository.upsertRules(rules)
            JSONObject().put("imported", rules.size)
        }
        "listReceived" -> {
            val keyword = args.optString(0).trim().take(100)
            val items = repository.searchReceivedNotifications(limit = args.optInt(1, 200).coerceIn(1, 500), keyword = keyword)
            JSONObject().put("items", JSONArray(Json.encodeToString(items)))
                .put("inboxEnabled", push.inboxEnabled)
        }
        "deleteReceived" -> {
            repository.deleteReceivedNotification(args.getLong(0))
            JSONObject()
        }
        "clearReceived" -> {
            repository.clearReceivedNotifications()
            JSONObject()
        }
        "setInboxEnabled" -> {
            push.inboxEnabled = args.getBoolean(0)
            push.state()
        }
        "getPushState" -> push.state()
        "listDevices" -> push.listDevices()
        "renameDevice" -> push.rename(args.getString(0))
        "removeDevice" -> push.remove(args.getString(0))
        "registerDevice" -> push.register()
        else -> throw IllegalArgumentException("지원하지 않는 요청입니다")
    }

    private fun ruleJson(rule: Rule): JSONObject {
        val result = JSONObject(Json.encodeToString(rule))
        val source = rule.filters.firstOrNull { it.type == "source.equals" }
            ?.config?.get("value")?.jsonPrimitive?.contentOrNull
        result.put("source", source ?: "notification")
        result.put("actionType", if (rule.actions.any { it.type == PushAction.TYPE }) "push" else "webhook")
        if (rule.conditionExpression == null) {
            val rows = JSONArray()
            rule.filters.filter { it.type !in setOf("package.equals", "source.equals") }.forEach {
                rows.put(JSONObject().put("type", it.type)
                    .put("value", it.config["value"]?.jsonPrimitive?.contentOrNull ?: "")
                    .put("operator", rule.filterOperator.name))
            }
            result.put("conditionExpression", JSONObject().put("rows", rows))
        }
        return result
    }

    companion object {
        const val MAX_IMPORT_CHARS = 1_048_576
    }
}

/** Push and device settings, behind an interface so rule tests need no Firebase. */
interface PushControls {
    var inboxEnabled: Boolean
    fun secret(alias: String): String?
    fun state(): JSONObject
    suspend fun listDevices(): JSONObject
    suspend fun rename(name: String): JSONObject
    suspend fun remove(deviceId: String): JSONObject
    suspend fun register(): JSONObject
}

object DefaultPushControls : PushControls {
    private val device get() = ServiceLocator.pushDevice

    override var inboxEnabled: Boolean
        get() = device.inboxEnabled
        set(value) { device.inboxEnabled = value }

    override fun secret(alias: String): String? = ServiceLocator.secureStore.getSecret(alias)

    override fun state(): JSONObject = JSONObject()
        .put("configured", ServiceLocator.relay.configured)
        .put("deviceId", device.id)
        .put("deviceName", device.name)
        .put("registered", device.registeredUid != null)
        .put("lastSyncAt", device.lastSyncAt)
        .put("lastError", device.lastError ?: "")
        .put("inboxEnabled", device.inboxEnabled)

    override suspend fun listDevices(): JSONObject {
        val devices = ServiceLocator.relay.listDevices()
        for (index in 0 until devices.length()) {
            val item = devices.getJSONObject(index)
            item.put("current", item.optString("id") == device.id)
        }
        return state().put("devices", devices)
    }

    override suspend fun rename(name: String): JSONObject {
        device.name = name
        PushRegistration.register()
        return state()
    }

    override suspend fun remove(deviceId: String): JSONObject {
        require(deviceId != device.id) { "이 기기는 로그아웃하면 목록에서 빠져요" }
        ServiceLocator.relay.deleteDevice(deviceId)
        return listDevices()
    }

    override suspend fun register(): JSONObject {
        PushRegistration.register()
        return state()
    }
}
