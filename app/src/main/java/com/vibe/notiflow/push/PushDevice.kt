package com.vibe.notiflow.push

import android.content.Context
import android.os.Build
import java.util.UUID

/** This install's identity and push preferences. Not secret: the relay authorizes by Firebase account. */
class PushDevice(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("notiflow.push", Context.MODE_PRIVATE)

    val id: String
        get() = prefs.getString(KEY_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_ID, it).apply()
        }

    var name: String
        get() = prefs.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: defaultName()
        set(value) {
            val trimmed = value.trim()
            require(trimmed.isNotEmpty() && trimmed.codePointCount(0, trimmed.length) <= 60) {
                "기기 이름은 1~60자로 입력해 주세요"
            }
            prefs.edit().putString(KEY_NAME, trimmed).apply()
        }

    /** Received pushes are kept on this device unless the user turns it off. */
    var inboxEnabled: Boolean
        get() = prefs.getBoolean(KEY_INBOX, true)
        set(value) { prefs.edit().putBoolean(KEY_INBOX, value).apply() }

    var registeredUid: String?
        get() = prefs.getString(KEY_REGISTERED_UID, null)
        set(value) { prefs.edit().putString(KEY_REGISTERED_UID, value).apply() }

    var lastSyncAt: Long
        get() = prefs.getLong(KEY_SYNC_AT, 0)
        set(value) { prefs.edit().putLong(KEY_SYNC_AT, value).apply() }

    var lastError: String?
        get() = prefs.getString(KEY_ERROR, null)
        set(value) { prefs.edit().putString(KEY_ERROR, value).apply() }

    private fun defaultName(): String {
        val model = Build.MODEL?.trim().orEmpty()
        val maker = Build.MANUFACTURER?.trim().orEmpty()
        val name = when {
            model.isEmpty() -> "Android"
            maker.isEmpty() || model.startsWith(maker, ignoreCase = true) -> model
            else -> "$maker $model"
        }
        return name.take(60)
    }

    private companion object {
        const val KEY_ID = "deviceId"
        const val KEY_NAME = "deviceName"
        const val KEY_INBOX = "inboxEnabled"
        const val KEY_REGISTERED_UID = "registeredUid"
        const val KEY_SYNC_AT = "lastSyncAt"
        const val KEY_ERROR = "lastError"
    }
}
