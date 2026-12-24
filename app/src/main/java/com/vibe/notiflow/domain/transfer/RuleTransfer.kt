package com.vibe.notiflow.domain.transfer

import com.vibe.notiflow.domain.action.PushAction
import com.vibe.notiflow.domain.model.ActionSpec
import com.vibe.notiflow.domain.model.ConditionExpression
import com.vibe.notiflow.domain.model.ConditionExpressionRow
import com.vibe.notiflow.domain.model.FilterOperator
import com.vibe.notiflow.domain.model.FilterSpec
import com.vibe.notiflow.domain.model.Rule
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject

object RuleTransfer {
    private const val SCHEMA_VERSION = 1
    private const val APP_NAME = "NotiFlow"
    const val MAX_RULES = 200

    fun exportRules(
        rules: List<Rule>,
        selectedRuleIds: Set<Long>,
        includeSecrets: Boolean,
        tokenResolver: (String) -> String?,
        nowMillis: () -> Long
    ): JSONObject {
        require(selectedRuleIds.isNotEmpty()) { "내보낼 규칙을 선택해 주세요" }

        val ruleIds = rules.map { it.id }.toSet()
        val missingIds = selectedRuleIds.filterNot { it in ruleIds }.sorted()
        require(missingIds.isEmpty()) { "선택한 규칙 일부를 찾지 못했어요. 목록을 새로고침해 주세요" }

        return JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("app", APP_NAME)
            .put("exportedAt", nowMillis())
            .put("includeSecrets", includeSecrets)
            .put("rules", JSONArray(rules.filter { it.id in selectedRuleIds }.map { rule ->
                exportRule(rule, includeSecrets, tokenResolver)
            }))
    }

    fun importRuleInputs(inputJson: JSONObject): List<JSONObject> {
        val schemaVersion = inputJson.optInt("schemaVersion", -1)
        require(inputJson.optString("app") == APP_NAME) { "NotiFlow에서 내보낸 규칙 파일을 선택해 주세요" }
        require(schemaVersion == SCHEMA_VERSION) { "지원하지 않는 규칙 파일 버전이에요 ($schemaVersion)" }

        val rules = inputJson.optJSONArray("rules")
        require(rules != null && rules.length() > 0) { "가져올 규칙이 없어요" }
        require(rules.length() <= MAX_RULES) { "규칙은 한 번에 ${MAX_RULES}개까지 가져올 수 있어요" }

        return (0 until rules.length()).map { index ->
            JSONObject(rules.getJSONObject(index).toString()).apply { remove("id") }
        }
    }

    private fun exportRule(
        rule: Rule,
        includeSecrets: Boolean,
        tokenResolver: (String) -> String?
    ): JSONObject {
        val expression = rule.conditionExpression ?: legacyExpression(rule.filters, rule.filterOperator)
        val source = rule.filters.firstOrNull { it.type == "source.equals" }
            ?.config?.stringValue("value")?.ifBlank { null } ?: "notification"
        val push = rule.actions.firstOrNull { it.type == PushAction.TYPE }
        return JSONObject()
            .put("id", rule.id)
            .put("name", rule.name)
            .put("source", source)
            .put("packageName", rule.targetPackages.firstOrNull().orEmpty())
            .put("conditionOperator", rule.filterOperator.name)
            .put("conditions", conditionsJson(expression))
            .put("conditionExpression", JSONObject(Json.encodeToString(expression)))
            .put("enabled", rule.enabled)
            .put("priority", rule.priority)
            .apply {
                if (push != null) {
                    put("actionType", "push")
                    put("push", JSONObject().put("targets", JSONArray(
                        push.config["targets"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty())))
                } else {
                    put("actionType", "webhook")
                    put("webhook", webhookJson(rule.actions.firstOrNull { it.type == "webhook.post" }, includeSecrets, tokenResolver))
                }
            }
    }

    private fun legacyExpression(filters: List<FilterSpec>, operator: FilterOperator): ConditionExpression {
        val legacyRows = filters
            .filter { it.type !in setOf("package.equals", "source.equals") }
            .mapNotNull { filter ->
                filter.config["value"]?.jsonPrimitive?.contentOrNull?.let { value ->
                    filter.type to value
                }
            }

        return ConditionExpression(
            legacyRows.mapIndexed { index, (type, value) ->
                ConditionExpressionRow(
                    type = type,
                    value = value,
                    operator = if (index < legacyRows.lastIndex) operator else null
                )
            }
        )
    }

    private fun conditionsJson(expression: ConditionExpression): JSONArray {
        return JSONArray(expression.rows.map { row ->
            JSONObject()
                .put("type", row.type)
                .put("value", row.value)
                .apply {
                    row.operator?.let { put("operator", it.name) }
                    if (row.openParen != 0) put("openParen", row.openParen)
                    if (row.closeParen != 0) put("closeParen", row.closeParen)
                }
        })
    }

    private fun webhookJson(
        action: ActionSpec?,
        includeSecrets: Boolean,
        tokenResolver: (String) -> String?
    ): JSONObject {
        val config = action?.config ?: return JSONObject()
        return JSONObject()
            .put("url", config.stringValue("url"))
            .put("method", config.stringValue("method"))
            .apply {
                config["headers"]?.jsonObject?.takeIf { it.isNotEmpty() }?.let { headers ->
                    put("headers", JSONObject(headers.toString()))
                }
                config.stringValue("payloadTemplate").takeIf { it.isNotBlank() }?.let { payloadTemplate ->
                    put("payloadTemplate", payloadTemplate)
                }
                val tokenRef = config.stringValue("tokenRef")
                if (includeSecrets && tokenRef.isNotBlank()) {
                    tokenResolver(tokenRef)?.takeIf { it.isNotBlank() }?.let { token ->
                        put("token", token)
                    }
                }
            }
    }

    private fun JsonObject.stringValue(name: String): String {
        return this[name]?.jsonPrimitive?.contentOrNull.orEmpty()
    }
}
