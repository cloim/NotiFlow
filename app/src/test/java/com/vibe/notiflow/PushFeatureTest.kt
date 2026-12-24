package com.vibe.notiflow

import com.vibe.notiflow.domain.action.PushAction
import com.vibe.notiflow.domain.action.PushMessage
import com.vibe.notiflow.domain.model.NotificationEvent
import com.vibe.notiflow.domain.model.Rule
import com.vibe.notiflow.domain.repo.RuleRepository
import com.vibe.notiflow.push.IncomingPush
import com.vibe.notiflow.push.PushOutcome
import com.vibe.notiflow.push.RelayException
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushFeatureTest {
    private val notification = NotificationEvent("com.example.shop", "택배 도착", "문 앞에 두었어요", postedAt = 10)

    private fun action(
        result: suspend (List<String>?, PushMessage) -> PushOutcome = { _, _ -> PushOutcome(1, 0, 0) }
    ): Pair<PushAction, MutableList<Pair<List<String>?, PushMessage>>> {
        val calls = mutableListOf<Pair<List<String>?, PushMessage>>()
        return PushAction(deviceId = { "phone-0001" }, appLabel = { if (it == "com.example.shop") "쇼핑" else null },
            send = { _, targets, message -> calls += targets to message; result(targets, message) }) to calls
    }

    @Test fun receivedPushIsNeverSentAgain() = runTest {
        val (push, calls) = action()
        val result = push.execute(notification.copy(source = "push"), buildJsonObject { })
        assertFalse(result.success)
        assertFalse(result.retryable)
        assertTrue(calls.isEmpty())
    }

    @Test fun notificationIsSentWithAppNameAndAllOtherDevicesByDefault() = runTest {
        val (push, calls) = action()
        val result = push.execute(notification, buildJsonObject { put("targets", JsonArray(emptyList())) })
        assertTrue(result.success)
        val (targets, message) = calls.single()
        assertNull(targets)
        assertEquals("택배 도착", message.title)
        assertEquals("문 앞에 두었어요", message.body)
        assertEquals("com.example.shop", message.data["packageName"])
        assertEquals("쇼핑", message.data["appName"])
    }

    @Test fun titleFallsBackAndLongTextIsTrimmedToRelayLimits() {
        val message = PushAction.message(notification.copy(title = null, text = "가".repeat(5000)), { "쇼핑" })
        assertEquals("쇼핑", message.title)
        assertEquals(2000, message.body.length)
        val share = PushAction.message(NotificationEvent("share", null, "https://example.com/a", postedAt = 1, source = "share"), { null })
        assertEquals("공유한 콘텐츠", share.title)
        assertEquals("https://example.com/a", share.data["url"])
        assertNull(share.data["packageName"])
    }

    @Test fun relayFailuresKeepTheirRetryDecision() = runTest {
        val (offline, _) = action { _, _ -> throw RelayException("네트워크 연결을 확인해 주세요", retryable = true) }
        assertTrue(offline.execute(notification, buildJsonObject { }).retryable)
        val (rejected, _) = action { _, _ -> throw RelayException("받을 기기가 없어요", retryable = false) }
        val result = rejected.execute(notification, buildJsonObject {
            put("targets", JsonArray(listOf(JsonPrimitive("tablet-0001"))))
        })
        assertFalse(result.success)
        assertFalse(result.retryable)
        assertEquals("받을 기기가 없어요", result.message)
    }

    @Test fun pushRuleNeedsNoWebhookAndKeepsTargets() {
        val rule = RuleInputFactory().build(JSONObject("""{"name":"다른 기기로","source":"notification","actionType":"push",
            "push":{"targets":["tablet-0001","tablet-0001"]}}"""), null)
        val action = rule.actions.single()
        assertEquals(PushAction.TYPE, action.type)
        assertEquals(listOf("tablet-0001"), action.config["targets"]!!.jsonArray.map { it.jsonPrimitive.content })
        val renamed = RuleInputFactory().build(JSONObject("""{"id":1,"name":"이름만 변경"}"""), rule.copy(id = 1))
        assertEquals(action, renamed.actions.single())
    }

    @Test fun receivedPushRulesMustUseWebhookAndTargetsAreValidated() {
        val loop = runCatching {
            RuleInputFactory().build(JSONObject("""{"name":"반사","source":"push","actionType":"push"}"""), null)
        }
        assertTrue(loop.exceptionOrNull() is IllegalArgumentException)
        val bad = runCatching {
            RuleInputFactory().build(JSONObject("""{"name":"x","source":"notification","actionType":"push","push":{"targets":["a b"]}}"""), null)
        }
        assertTrue(bad.exceptionOrNull() is IllegalArgumentException)
        val webhook = RuleInputFactory().build(JSONObject("""{"name":"받은 푸시 저장","source":"push",
            "webhook":{"url":"https://example.com/hook"}}"""), null)
        assertEquals("webhook.post", webhook.actions.single().type)
    }

    @Test fun incomingPushBecomesAPushEventWithTheOriginalApp() {
        assertNull(IncomingPush.parse(mapOf("type" to "other", "id" to "1")))
        val push = IncomingPush.parse(mapOf("type" to "notiflow.push", "id" to "p1", "fromDevice" to "phone-0001",
            "fromName" to "내 폰", "title" to "택배", "body" to "도착", "sentAt" to "42",
            "packageName" to "com.example.shop"))!!
        val event = push.toEvent()
        assertEquals("push", event.source)
        assertEquals("com.example.shop", event.packageName)
        assertEquals("push:p1", event.eventId)
        assertEquals("내 폰", event.extras["fromName"])
        assertEquals(42L, event.postedAt)
        assertFalse(push.extra.containsKey("title"))
    }

    @Test fun importIsAllOrNothing() = runTest {
        val repository = mockk<RuleRepository>()
        coEvery { repository.upsertRules(any()) } answers { firstArg<List<Rule>>().map { 1L } }
        val management = RuleManagement(repository, push = mockk(relaxed = true))
        fun file(vararg rules: String) = JSONObject().put("schemaVersion", 1).put("app", "NotiFlow")
            .put("rules", JSONArray(rules.map { JSONObject(it) })).toString()
        val good = """{"id":7,"name":"규칙","source":"share","webhook":{"url":"https://example.com/hook"}}"""
        val bad = """{"name":"잘못","source":"share","webhook":{"url":"ftp://example.com"}}"""

        val failure = runCatching { management.execute("importRules", JSONArray().put(file(good, bad))) }
        assertTrue(failure.exceptionOrNull()!!.message!!.startsWith("2번째 규칙"))
        coVerify(exactly = 0) { repository.upsertRules(any()) }

        val result = management.execute("importRules", JSONArray().put(file(good, good)))
        assertEquals(2, result.getInt("imported"))
        coVerify { repository.upsertRules(match { rules -> rules.size == 2 && rules.all { it.id == 0L } }) }
    }
}
