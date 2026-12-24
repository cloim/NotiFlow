package com.vibe.notiflow.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

class NotiFlowMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushRegistration.schedule(this)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val push = IncomingPush.parse(message.data) ?: return
        // onMessageReceived already runs off the main thread; storing and showing is local and quick.
        runBlocking { PushInbox.receive(this@NotiFlowMessagingService, push) }
    }
}
