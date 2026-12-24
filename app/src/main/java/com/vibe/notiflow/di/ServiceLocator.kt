package com.vibe.notiflow.di

import android.content.Context
import androidx.room.Room
import com.vibe.notiflow.data.local.NotiFlowDatabase
import com.vibe.notiflow.data.local.SecureStore
import com.cloimism.notiflow.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import com.vibe.notiflow.domain.action.ActionRegistry
import com.vibe.notiflow.domain.action.PushAction
import com.vibe.notiflow.domain.action.WebhookPostAction
import com.vibe.notiflow.domain.engine.RuleEngine
import com.vibe.notiflow.domain.filter.FilterRegistry
import com.vibe.notiflow.domain.filter.EventSourceFilter
import com.vibe.notiflow.domain.filter.MimeTypeFilter
import com.vibe.notiflow.domain.filter.PackageEqualsFilter
import com.vibe.notiflow.domain.filter.TextContainsFilter
import com.vibe.notiflow.domain.filter.TextRegexFilter
import com.vibe.notiflow.domain.filter.TitleContainsFilter
import com.vibe.notiflow.domain.repo.RuleRepository
import com.vibe.notiflow.push.PushDevice
import com.vibe.notiflow.push.RelayClient
import com.vibe.notiflow.worker.WorkManagerRetryScheduler
import kotlinx.coroutines.tasks.await

object ServiceLocator {
    private lateinit var appContext: Context

    private val db: NotiFlowDatabase by lazy {
        Room.databaseBuilder(appContext, NotiFlowDatabase::class.java, "notiflow.db")
            .addMigrations(NotiFlowDatabase.MIGRATION_1_2)
            .addMigrations(NotiFlowDatabase.MIGRATION_2_3)
            .build()
    }

    val secureStore: SecureStore by lazy { SecureStore(appContext) }
    val ruleRepository: RuleRepository by lazy {
        RuleRepository(db.ruleDao(), db.logDao(), db.receivedNotificationDao())
    }

    private val filterRegistry: FilterRegistry by lazy {
        FilterRegistry(listOf(PackageEqualsFilter(), TitleContainsFilter(), TextContainsFilter(), TextRegexFilter(), EventSourceFilter(), MimeTypeFilter()))
    }
    val pushDevice: PushDevice by lazy { PushDevice(appContext) }
    val relay: RelayClient by lazy {
        RelayClient(BuildConfig.RELAY_URL, idToken = {
            FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token
        })
    }
    private val pushAction: PushAction by lazy {
        PushAction(
            deviceId = { pushDevice.id },
            appLabel = { packageName ->
                runCatching {
                    val pm = appContext.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                }.getOrNull()
            },
            send = { from, targets, message -> relay.push(from, targets, message.title, message.body, message.data) }
        )
    }
    private val actionRegistry: ActionRegistry by lazy { ActionRegistry(listOf(WebhookPostAction(secureStore), pushAction)) }

    val ruleEngine: RuleEngine by lazy {
        RuleEngine(ruleRepository, filterRegistry, actionRegistry, WorkManagerRetryScheduler(appContext))
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }
}
