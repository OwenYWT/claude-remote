package com.clauderemote

import android.app.Application
import com.clauderemote.data.TokenStore
import com.clauderemote.notification.NotificationRouter
import com.clauderemote.notification.PushRegistrationBus
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

class ClaudeRemoteApp : Application() {
    override fun onCreate() {
        super.onCreate()

        NotificationRouter.ensureChannel(this)
        val tokenStore = TokenStore(this)

        // Firebase setup is optional. If google-services.json is absent, skip push registration.
        val firebaseApp = FirebaseApp.initializeApp(this)
        if (firebaseApp != null) {
            tokenStore.pushConfigured = true
            PushRegistrationBus.update(configured = true, token = tokenStore.pushToken)
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token ->
                    tokenStore.pushToken = token
                    PushRegistrationBus.update(configured = true, token = token)
                }
                .addOnFailureListener {
                    // Push is optional for local-first mode.
                    PushRegistrationBus.update(configured = true, token = tokenStore.pushToken)
                }
        } else {
            tokenStore.pushConfigured = false
            tokenStore.pushToken = null
            PushRegistrationBus.update(configured = false, token = null)
        }
    }
}
