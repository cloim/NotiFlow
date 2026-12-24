package com.vibe.notiflow

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.util.TypedValue
import androidx.work.Operation
import androidx.work.WorkManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.vibe.notiflow.domain.model.NotificationEvent
import com.vibe.notiflow.share.ShareReceiverActivity
import io.mockk.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.android.controller.ActivityController
import com.vibe.notiflow.domain.model.ActionSpec
import com.vibe.notiflow.domain.model.FilterSpec
import com.vibe.notiflow.domain.model.Rule
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ShareReceiverActivityTest {
    private val auth = mockk<FirebaseAuth>()
    private val work = mockk<WorkManager>()

    @Before fun prepare() {
        mockkStatic(FirebaseAuth::class)
        mockkObject(WorkManager.Companion)
        every { FirebaseAuth.getInstance() } returns auth
        every { WorkManager.getInstance(any()) } returns work
        every { work.enqueueUniqueWork(any(), any(), any<androidx.work.OneTimeWorkRequest>()) } returns mockk<Operation>()
    }

    private val defaultFindRules = ShareReceiverActivity.findRules

    @After fun cleanup() {
        ShareReceiverActivity.findRules = defaultFindRules
        unmockkAll()
    }

    private fun signIn() {
        val user = mockk<FirebaseUser>()
        every { user.uid } returns "share-test-user"
        every { auth.currentUser } returns user
    }

    private fun shareRule(id: Long, name: String) = Rule(id, name, true, 100, emptyList(),
        listOf(FilterSpec("source.equals", buildJsonObject { put("value", "share") })),
        actions = listOf(ActionSpec("webhook.post", buildJsonObject {})))

    private fun share(): Pair<ActivityController<ShareReceiverActivity>, ShareReceiverActivity> {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://example.com/shared-page")
        val controller = Robolectric.buildActivity(ShareReceiverActivity::class.java, intent).setup()
        return controller to controller.get()
    }

    private fun idleUntil(condition: () -> Boolean) = runBlocking {
        withTimeout(10000) {
            while (!condition()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
    }

    private fun inboxFiles(activity: ShareReceiverActivity) =
        File(activity.filesDir, "share-inbox").listFiles().orEmpty().map { it.name }

    @Test fun twoMatchingRulesAskWhichToRunAndOnlyTheChosenOnesAreQueued() {
        signIn()
        ShareReceiverActivity.findRules = { listOf(shareRule(2, "A90으로 보내기"), shareRule(1, "링크 저장")) }
        val requests = mutableListOf<androidx.work.OneTimeWorkRequest>()
        every { work.enqueueUniqueWork(any(), any(), capture(requests)) } returns mockk<Operation>()
        val (controller, activity) = share()
        idleUntil { ShadowAlertDialog.getLatestAlertDialog() != null }
        val dialog = ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        assertTrue(dialog.isShowing)
        verify(exactly = 0) { work.enqueueUniqueWork(any(), any(), any<androidx.work.OneTimeWorkRequest>()) }
        dialog.listView.performItemClick(dialog.listView.getChildAt(1), 1, 1)
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idleUntil { activity.isFinishing }
        assertEquals(listOf(2L), requests.single().workSpec.input.getLongArray("ruleIds")?.toList())
        assertFalse(inboxFiles(activity).any { it.endsWith(".choosing") })
        controller.pause().stop().destroy()
    }

    @Test fun cancellingTheChoiceDropsTheShare() {
        signIn()
        ShareReceiverActivity.findRules = { listOf(shareRule(2, "A90으로 보내기"), shareRule(1, "링크 저장")) }
        val (controller, activity) = share()
        idleUntil { ShadowAlertDialog.getLatestAlertDialog() != null }
        val dialog = ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        idleUntil { activity.isFinishing }
        assertEquals("공유를 취소했어요", ShadowToast.getTextOfLatestToast())
        verify(exactly = 0) { work.enqueueUniqueWork(any(), any(), any<androidx.work.OneTimeWorkRequest>()) }
        assertTrue(inboxFiles(activity).isEmpty())
        controller.pause().stop().destroy()
    }

    /** Shares once, toggles the given rows, presses [button] and returns the checks the dialog opened with. */
    private fun shareAndAnswer(rules: List<Rule>, toggle: List<Int>, button: Int): List<Boolean> {
        ShareReceiverActivity.findRules = { rules }
        ShadowAlertDialog.reset()
        val (controller, activity) = share()
        idleUntil { ShadowAlertDialog.getLatestAlertDialog() != null }
        val dialog = ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
        shadowOf(Looper.getMainLooper()).idle()
        val opened = rules.indices.map { dialog.listView.isItemChecked(it) }
        toggle.forEach { dialog.listView.performItemClick(dialog.listView.getChildAt(it), it, it.toLong()) }
        dialog.getButton(button).performClick()
        idleUntil { activity.isFinishing }
        controller.pause().stop().destroy()
        return opened
    }

    @Test fun theLastChoiceIsRestoredOnTheNextShare() {
        signIn()
        val run = android.app.AlertDialog.BUTTON_POSITIVE
        val cancel = android.app.AlertDialog.BUTTON_NEGATIVE
        val push = shareRule(2, "A90으로 보내기")
        val link = shareRule(1, "링크 저장")
        val added = shareRule(3, "새 규칙")
        assertEquals(listOf(true, true), shareAndAnswer(listOf(push, link), listOf(1), run))
        // A cancelled dialog does not change what is remembered.
        assertEquals(listOf(true, false), shareAndAnswer(listOf(push, link), listOf(0, 1), cancel))
        // A rule shown for the first time starts checked.
        assertEquals(listOf(true, false, true), shareAndAnswer(listOf(push, link, added), listOf(2), run))
        // Only remembered-off rules match: start with everything checked instead of nothing to run.
        assertEquals(listOf(true, true), shareAndAnswer(listOf(link, added), listOf(1), run))
        // Running with a rule checked turns it back on; rules not shown keep their state.
        assertEquals(listOf(true, true, false), shareAndAnswer(listOf(push, link, added), emptyList(), run))
    }

    @Test fun signedInShareQueuesTheContentWithoutLaunchingTheAppScreen() {
        signIn()
        ShareReceiverActivity.findRules = { listOf(shareRule(1, "링크 저장")) }
        val (controller, activity) = share()
        idleUntil { activity.isFinishing }
        assertNull(ShadowAlertDialog.getLatestAlertDialog()) // One matching rule runs without asking.
        val transparent = TypedValue()
        assertTrue(activity.theme.resolveAttribute(android.R.attr.windowIsTranslucent, transparent, true))
        assertTrue(transparent.data != 0)
        assertNull(shadowOf(activity).nextStartedActivity)
        verify(exactly = 1) { work.enqueueUniqueWork(any(), any(), any<androidx.work.OneTimeWorkRequest>()) }
        val files = File(activity.filesDir, "share-inbox").listFiles().orEmpty().filter { it.extension == "json" }
        assertEquals(1, files.size)
        val event = Json.decodeFromString<NotificationEvent>(files.single().readText())
        assertEquals("https://example.com/shared-page", event.text)
        assertEquals("text/uri-list", event.mimeType)
        assertEquals("share", event.source)
        assertNull(ShadowToast.getTextOfLatestToast()) // Success is shown only after the worker executes.
        controller.pause().stop().destroy()
    }

    @Test fun signedOutShareShowsFailureWithoutOpeningGoogleLogin() {
        every { auth.currentUser } returns null
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://example.com/shared-page")
        val controller = Robolectric.buildActivity(ShareReceiverActivity::class.java, intent).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.isFinishing)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals("공유 실패: 먼저 NotiFlow에서 로그인해 주세요", ShadowToast.getTextOfLatestToast())
        verify(exactly = 0) { work.enqueueUniqueWork(any(), any(), any<androidx.work.OneTimeWorkRequest>()) }
        controller.pause().stop().destroy()
    }

    @Test fun sharesResolveToTheTransparentReceiverAndNotMainActivity() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName)
        @Suppress("DEPRECATION")
        val targets = context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }
        assertTrue(targets.contains(ShareReceiverActivity::class.java.name))
        assertFalse(targets.contains(MainActivity::class.java.name))
    }
}
