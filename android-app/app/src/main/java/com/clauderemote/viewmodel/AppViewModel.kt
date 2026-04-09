package com.clauderemote.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clauderemote.data.BridgeWebSocketClient
import com.clauderemote.data.ConnectionState
import com.clauderemote.data.TokenStore
import com.clauderemote.model.AutoApproveRule
import com.clauderemote.model.OutputEvent
import com.clauderemote.model.PermissionRequest
import com.clauderemote.model.SessionInfo
import com.clauderemote.notification.PushRegistrationBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AppUiState(
    val sessions: List<SessionInfo> = emptyList(),
    val currentSessionId: String? = null,
    val outputEvents: List<OutputEvent> = emptyList(),
    val pendingPermissions: List<PermissionRequest> = emptyList(),
    val pairError: String? = null,
    val sendError: String? = null,
    val serverUrl: String = "",
    val pairCode: String = "",
    val deviceName: String = "",
    val pushConfigured: Boolean = false,
    val pushToken: String? = null,
    val controlMode: String = "monitor",
    val autoApproveRules: List<AutoApproveRule> = emptyList(),
)

class AppViewModel(application: Application) : AndroidViewModel(application) {
    val tokenStore = TokenStore(application)
    val wsClient = BridgeWebSocketClient()
    private var pendingPairCode: String? = null
    private var lastRegisteredPushToken: String? = null

    private val _uiState = MutableStateFlow(AppUiState(
        currentSessionId = tokenStore.currentSessionId,
        serverUrl = tokenStore.serverUrl ?: "",
        deviceName = tokenStore.deviceName,
        pushConfigured = tokenStore.pushConfigured,
        pushToken = tokenStore.pushToken
    ))
    val uiState: StateFlow<AppUiState> = _uiState

    val connectionState: StateFlow<ConnectionState> = wsClient.connectionState

    init {
        // Collect WebSocket messages
        viewModelScope.launch {
            wsClient.messages.collect { msg ->
                when (msg.type) {
                    "auth_required" -> {
                        pendingPairCode?.let { code ->
                            wsClient.pair(code, tokenStore.deviceName)
                            pendingPairCode = null
                        }
                    }
                    "hydration" -> {
                        val hydratedSessions = msg.sessions ?: emptyList()
                        val hydratedApprovals = msg.pendingApprovals ?: emptyList()
                        val hydratedRules = msg.autoRules ?: emptyList()
                        val persistedSessionId = tokenStore.currentSessionId
                        val currentSessionId =
                            persistedSessionId?.takeIf { sessionId ->
                                hydratedSessions.any { session -> session.id == sessionId }
                            }
                        if (persistedSessionId != null && currentSessionId == null) {
                            tokenStore.currentSessionId = null
                        }
                        _uiState.update {
                            it.copy(
                                sessions = hydratedSessions,
                                pendingPermissions = hydratedApprovals,
                                currentSessionId = currentSessionId,
                                autoApproveRules = hydratedRules
                            )
                        }
                        if (currentSessionId != null && hydratedSessions.any { session -> session.id == currentSessionId }) {
                            _uiState.update { it.copy(outputEvents = emptyList()) }
                            wsClient.subscribe(currentSessionId)
                        }
                        syncPushTokenIfAvailable()
                    }
                    "sessions" -> {
                        _uiState.update { it.copy(sessions = msg.sessions ?: emptyList()) }
                    }
                    "output" -> {
                        val event = msg.event ?: return@collect
                        if (msg.sessionId == _uiState.value.currentSessionId) {
                            _uiState.update {
                                it.copy(outputEvents = it.outputEvents + event)
                            }
                        }
                    }
                    "permission_request" -> {
                        val req = PermissionRequest(
                            id = msg.id ?: return@collect,
                            sessionId = msg.sessionId ?: "",
                            tool = msg.tool ?: "",
                            input = msg.input,
                            description = msg.description ?: "",
                            timestamp = msg.timestamp ?: System.currentTimeMillis(),
                            recoverable = msg.recoverable ?: true
                        )
                        _uiState.update {
                            val filtered = it.pendingPermissions.filterNot { existing -> existing.id == req.id }
                            it.copy(pendingPermissions = filtered + req)
                        }
                    }
                    "session_status" -> {
                        val sid = msg.sessionId ?: return@collect
                        val status = msg.status ?: return@collect
                        _uiState.update { state ->
                            state.copy(
                                sessions = state.sessions.map {
                                    if (it.id == sid) it.copy(status = status) else it
                                }
                            )
                        }
                    }
                    "auth_ok" -> {
                        msg.token?.let { tokenStore.token = it }
                        _uiState.update { it.copy(pairError = null) }
                        syncPushTokenIfAvailable()
                    }
                    "auth_failed" -> {
                        tokenStore.token = null
                        _uiState.update { it.copy(pairError = msg.reason ?: "Auth failed") }
                    }
                    "error" -> {
                        _uiState.update { it.copy(pairError = msg.reason ?: "Connection error") }
                    }
                    "control_mode" -> {
                        val mode = msg.mode ?: "monitor"
                        _uiState.update { it.copy(controlMode = mode) }
                    }
                    "auto_rules" -> {
                        val rules = msg.rules ?: emptyList()
                        _uiState.update { it.copy(autoApproveRules = rules) }
                    }
                    "connected" -> Unit
                }
            }
        }

        viewModelScope.launch {
            PushRegistrationBus.state.collect { pushState ->
                tokenStore.pushConfigured = pushState.configured
                tokenStore.pushToken = pushState.token
                syncPushTokenIfAvailable()
            }
        }

        // Auto-connect if already paired
        if (tokenStore.isPaired) {
            connect(tokenStore.serverUrl!!, tokenStore.token)
        }
    }

    fun connect(url: String, token: String?) {
        tokenStore.serverUrl = url
        _uiState.update { it.copy(serverUrl = url) }
        wsClient.connect(url, token)
    }

    fun pair(url: String, code: String) {
        _uiState.update { it.copy(serverUrl = url, pairCode = code, pairError = null) }
        tokenStore.serverUrl = url
        pendingPairCode = code
        wsClient.connect(url, null)
    }

    fun selectSession(sessionId: String) {
        tokenStore.currentSessionId = sessionId
        _uiState.update { it.copy(currentSessionId = sessionId, outputEvents = emptyList()) }
        wsClient.subscribe(sessionId)
    }

    fun openSession(sessionId: String) {
        selectSession(sessionId)
    }

    fun updateDeviceName(deviceName: String) {
        val normalized = deviceName.trim()
        if (normalized.isEmpty()) {
            return
        }
        tokenStore.deviceName = normalized
        _uiState.update { it.copy(deviceName = normalized) }
    }

    fun sendPrompt(prompt: String) {
        val sessionId = _uiState.value.currentSessionId ?: return
        if (!wsClient.sendPrompt(sessionId, prompt)) {
            _uiState.update { it.copy(sendError = "发送失败，连接已断开") }
        } else {
            _uiState.update { it.copy(sendError = null) }
        }
    }

    fun createSession(cwd: String, prompt: String? = null) {
        wsClient.createSession(cwd, prompt)
    }

    fun approvePermission(approvalId: String, allow: Boolean) {
        val permission = _uiState.value.pendingPermissions.find { it.id == approvalId } ?: return
        if (!permission.recoverable) {
            dismissPermission(approvalId)
            return
        }
        wsClient.approvePermission(approvalId, if (allow) "allow" else "deny")
        _uiState.update { state ->
            state.copy(
                pendingPermissions = state.pendingPermissions.filter { it.id != approvalId }
            )
        }
    }

    fun answerQuestion(approvalId: String, answer: String) {
        wsClient.approvePermission(approvalId, "deny_with_message", answer)
        _uiState.update { state ->
            state.copy(
                pendingPermissions = state.pendingPermissions.filter { it.id != approvalId }
            )
        }
    }

    fun dismissPermission(approvalId: String) {
        wsClient.dismissPermission(approvalId)
        _uiState.update { state ->
            state.copy(
                pendingPermissions = state.pendingPermissions.filter { it.id != approvalId }
            )
        }
    }

    fun stopSession(sessionId: String) {
        wsClient.stopSession(sessionId)
    }

    fun clearSendError() {
        _uiState.update { it.copy(sendError = null) }
    }

    fun removeSession(sessionId: String) {
        wsClient.removeSession(sessionId)
        // Optimistic removal from local state
        _uiState.update { state ->
            state.copy(
                sessions = state.sessions.filter { it.id != sessionId },
                currentSessionId = if (state.currentSessionId == sessionId) null else state.currentSessionId,
                outputEvents = if (state.currentSessionId == sessionId) emptyList() else state.outputEvents
            )
        }
        if (tokenStore.currentSessionId == sessionId) {
            tokenStore.currentSessionId = null
        }
    }

    fun refreshSessions() {
        wsClient.listSessions()
    }

    fun setControlMode(mode: String) {
        wsClient.setControlMode(mode)
    }

    fun sendQuickCommand(command: String) {
        val sessionId = _uiState.value.currentSessionId ?: return
        wsClient.sendPrompt(sessionId, command)
    }

    fun addAutoRule(tool: String, action: String, pathPattern: String? = null) {
        wsClient.addAutoRule(tool, action, pathPattern)
    }

    fun removeAutoRule(ruleId: String) {
        wsClient.removeAutoRule(ruleId)
    }

    fun unpair() {
        wsClient.disconnect()
        tokenStore.clear()
        lastRegisteredPushToken = null
        _uiState.update { AppUiState() }
    }

    private fun syncPushTokenIfAvailable() {
        _uiState.update {
            it.copy(
                pushConfigured = tokenStore.pushConfigured,
                pushToken = tokenStore.pushToken
            )
        }
        if (!tokenStore.pushConfigured) {
            return
        }
        // Only register when WebSocket is authenticated
        if (wsClient.connectionState.value != ConnectionState.AUTHENTICATED) {
            return
        }
        val pushToken = tokenStore.pushToken ?: return
        if (pushToken == lastRegisteredPushToken) {
            return
        }
        wsClient.registerPushToken(pushToken)
        lastRegisteredPushToken = pushToken
    }
}
