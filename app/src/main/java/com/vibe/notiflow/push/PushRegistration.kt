package com.vibe.notiflow.push

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cloimism.notiflow.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.vibe.notiflow.di.ServiceLocator
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.tasks.await

/** Keeps this install's FCM token registered with the relay under the signed-in account. */
object PushRegistration {
    private const val WORK = "push-registration"

    /** Registers in the background, retrying until the network allows it. */
    fun schedule(context: Context) {
        if (FirebaseAuth.getInstance().currentUser == null || !ServiceLocator.relay.configured) return
        val request = OneTimeWorkRequestBuilder<PushRegistrationWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    suspend fun register() {
        val device = ServiceLocator.pushDevice
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: throw RelayException("Google 계정으로 로그인해 주세요", false)
        try {
            val token = FirebaseMessaging.getInstance().token.await()
            ServiceLocator.relay.register(device.id, device.name, token, BuildConfig.VERSION_NAME)
            device.registeredUid = uid
            device.lastSyncAt = System.currentTimeMillis()
            device.lastError = null
        } catch (error: RelayException) {
            device.lastError = error.message
            throw error
        } catch (error: Exception) {
            device.lastError = "푸시 토큰을 받지 못했어요. Google Play 서비스를 확인해 주세요"
            throw RelayException(device.lastError!!, retryable = true)
        }
    }

    /** Called before sign-out while the ID token is still valid. Failures do not block sign-out. */
    suspend fun unregister() {
        val device = ServiceLocator.pushDevice
        runCatching { if (device.registeredUid != null) ServiceLocator.relay.deleteDevice(device.id) }
        runCatching { FirebaseMessaging.getInstance().deleteToken().await() }
        device.registeredUid = null
        device.lastError = null
        device.lastSyncAt = 0
    }
}

class PushRegistrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        PushRegistration.register()
        Result.success()
    } catch (error: RelayException) {
        if (error.retryable && runAttemptCount < 5) Result.retry() else Result.failure()
    }
}
