package com.vibe.notiflow.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.cloimism.notiflow.R
import com.google.firebase.auth.FirebaseAuth
import com.vibe.notiflow.MainActivity
import com.vibe.notiflow.di.ServiceLocator
import com.vibe.notiflow.domain.model.NotificationEvent
import com.vibe.notiflow.domain.model.ReceivedNotification
import java.io.File
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A push from another NotiFlow device of the same account. */
data class IncomingPush(
    val id: String,
    val fromDevice: String,
    val fromName: String,
    val title: String,
    val body: String,
    val sentAt: Long,
    val extra: Map<String, String>
) {
    fun toEvent() = NotificationEvent(
        packageName = extra["packageName"].orEmpty().ifBlank { "push" },
        title = title.ifBlank { null },
        text = body.ifBlank { null },
        extras = extra + mapOf("fromDevice" to fromDevice, "fromName" to fromName),
        postedAt = sentAt,
        source = "push",
        eventId = "push:$id"
    )

    companion object {
        private val reserved = setOf("type", "id", "fromDevice", "fromName", "title", "body", "sentAt")

        fun parse(data: Map<String, String>): IncomingPush? {
            if (data["type"] != "notiflow.push") return null
            val id = data["id"]?.takeIf { it.isNotBlank() } ?: return null
            return IncomingPush(
                id = id,
                fromDevice = data["fromDevice"].orEmpty(),
                fromName = data["fromName"].orEmpty().ifBlank { "다른 기기" },
                title = data["title"].orEmpty(),
                body = data["body"].orEmpty(),
                sentAt = data["sentAt"]?.toLongOrNull() ?: System.currentTimeMillis(),
                extra = data.filterKeys { it !in reserved }
            )
        }
    }
}

object PushInbox {
    const val KEEP = 500
    const val KEEP_DAYS = 30L
    private const val CHANNEL = "push"

    /** Stores, shows and hands the push to the rule engine. Runs on the FCM service thread. */
    suspend fun receive(context: Context, push: IncomingPush) {
        if (FirebaseAuth.getInstance().currentUser == null) return
        if (ServiceLocator.pushDevice.inboxEnabled) {
            val now = System.currentTimeMillis()
            ServiceLocator.ruleRepository.saveReceivedNotification(ReceivedNotification(
                title = push.title.ifBlank { null },
                body = push.body.ifBlank { null },
                sender = push.fromName,
                data = push.extra + mapOf("fromDevice" to push.fromDevice, "pushId" to push.id,
                    "sentAt" to push.sentAt.toString()),
                receivedAt = now
            ))
            ServiceLocator.ruleRepository.pruneReceivedNotifications(now - KEEP_DAYS * 86_400_000, KEEP)
        }
        show(context, push)
        enqueueRules(context, push.toEvent())
    }

    private fun show(context: Context, push: IncomingPush) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "다른 기기에서 받은 알림",
                NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(context, push.id.hashCode(),
            Intent(context, MainActivity::class.java).putExtra("openInbox", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val app = push.extra["appName"].orEmpty()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_push)
            .setContentTitle(push.title.ifBlank { "${push.fromName}에서 보낸 알림" })
            .setContentText(push.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(push.body))
            .setSubText(if (app.isBlank()) push.fromName else "${push.fromName} · $app")
            .setWhen(push.sentAt)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(push.id.hashCode(), notification)
    }

    private fun enqueueRules(context: Context, event: NotificationEvent) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val directory = File(context.filesDir, "push-events").apply { mkdirs() }
        val file = File(directory, "${UUID.randomUUID()}.json")
        file.writeText(Json.encodeToString(event))
        val request = OneTimeWorkRequestBuilder<PushEventWorker>()
            .setInputData(workDataOf("eventFile" to file.name, "ownerUid" to uid))
            .build()
        WorkManager.getInstance(context).enqueue(request)
    }
}

/** Runs rules for a received push outside the short FCM callback. */
class PushEventWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val name = inputData.getString("eventFile") ?: return Result.failure()
        if (!Regex("[a-f0-9-]+\\.json").matches(name)) return Result.failure()
        val file = File(applicationContext.filesDir, "push-events/$name")
        if (!file.exists()) return Result.success()
        try {
            if (FirebaseAuth.getInstance().currentUser?.uid != inputData.getString("ownerUid")) return Result.success()
            ServiceLocator.ruleEngine.process(Json.decodeFromString<NotificationEvent>(file.readText()))
            return Result.success()
        } finally {
            file.delete()
        }
    }
}
