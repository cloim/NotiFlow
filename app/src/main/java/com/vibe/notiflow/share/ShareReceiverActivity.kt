package com.vibe.notiflow.share

import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.vibe.notiflow.di.ServiceLocator
import com.vibe.notiflow.domain.action.PushAction
import com.vibe.notiflow.domain.model.NotificationEvent
import com.vibe.notiflow.domain.model.Rule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Transparent transient task: copy URI grants, then queue the share and return to the sending app.
 * When two or more share rules match, a small dialog over the sending app asks which ones to run.
 */
class ShareReceiverActivity : ComponentActivity() {
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) { finish(); return }
        lifecycleScope.launch {
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            if (uid == null) {
                Toast.makeText(applicationContext, "공유 실패: 먼저 NotiFlow에서 로그인해 주세요", Toast.LENGTH_LONG).show()
                close()
                return@launch
            }
            val inbox = ShareInbox(applicationContext)
            val event = try {
                withContext(Dispatchers.IO) { inbox.receive(intent) }
            } catch (_: CancellationException) {
                close() // A system-terminated receiver must not show an incorrect success.
                return@launch
            } catch (_: Exception) {
                Toast.makeText(applicationContext, "공유 실패: 원본 앱에서 다시 공유해 주세요", Toast.LENGTH_LONG).show()
                close()
                return@launch
            }
            // Without a usable rule list the share runs every matching rule, as before.
            val rules = runCatching { withContext(Dispatchers.IO) { findRules(event) } }.getOrDefault(emptyList())
            if (rules.size < 2) {
                withContext(Dispatchers.IO) { inbox.release(event, uid) }
                close()
            } else {
                choose(rules) { chosen ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            if (chosen == null) inbox.discard(event) else inbox.release(event, uid, chosen)
                        }
                        if (chosen == null) {
                            Toast.makeText(applicationContext, "공유를 취소했어요", Toast.LENGTH_SHORT).show()
                        }
                        close()
                    }
                }
            }
        }
    }

    /** Shows the matching [rules], all checked; calls [done] once with the chosen ids, or null when cancelled. */
    private fun choose(rules: List<Rule>, done: (Set<Long>?) -> Unit) {
        val checked = BooleanArray(rules.size) { true }
        var finished = false
        val finish: (Set<Long>?) -> Unit = { chosen -> if (!finished) { finished = true; done(chosen) } }
        val labels = rules.map(::label).toTypedArray<CharSequence>()
        val alert = AlertDialog.Builder(this, dialogTheme())
            .setTitle("실행할 규칙을 골라 주세요")
            .setMultiChoiceItems(labels, checked) { shown, which, isChecked ->
                checked[which] = isChecked
                (shown as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = checked.any { it }
            }
            .setPositiveButton("실행") { _, _ ->
                finish(rules.filterIndexed { index, _ -> checked[index] }.map { it.id }.toSet())
            }
            .setNegativeButton("취소") { _, _ -> finish(null) }
            .setOnCancelListener { finish(null) }
            .create()
        alert.setOnDismissListener { finish(null) }
        dialog = alert
        alert.show()
    }

    private fun label(rule: Rule): CharSequence {
        val action = if (rule.actions.any { it.type == PushAction.TYPE }) "내 다른 기기로 보내기" else "웹훅 실행"
        return SpannableStringBuilder(rule.name).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val start = length
            append("\n").append(action)
            setSpan(RelativeSizeSpan(0.85f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun dialogTheme(): Int {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return if (night) android.R.style.Theme_DeviceDefault_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    }

    private fun close() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }

    companion object {
        /** The rules a share would run; replaceable in tests. */
        internal var findRules: suspend (NotificationEvent) -> List<Rule> = { ServiceLocator.ruleEngine.matchingRules(it) }
    }
}
