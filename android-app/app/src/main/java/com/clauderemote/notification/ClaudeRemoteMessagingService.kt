package com.clauderemote.notification

import com.clauderemote.data.TokenStore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class ClaudeRemoteMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        TokenStore(applicationContext).apply {
            pushConfigured = true
            pushToken = token
        }
        PushRegistrationBus.update(configured = true, token = token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val data = message.data
        if (data["type"] != "permission_request") {
            return
        }

        val approvalId = data["approvalId"] ?: return
        val sessionId = data["sessionId"] ?: return
        val toolName = data["toolName"] ?: "Approval"
        val description = data["description"] ?: "Claude Code is waiting for approval"

        NotificationRouter.showPermissionRequest(
            context = applicationContext,
            approvalId = approvalId,
            sessionId = sessionId,
            toolName = toolName,
            description = description
        )
    }
}
