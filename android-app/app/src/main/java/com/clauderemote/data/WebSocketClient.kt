package com.clauderemote.data

import com.clauderemote.model.AutoApproveRuleInput
import com.clauderemote.model.ClientMessage
import com.clauderemote.model.ServerMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    AUTHENTICATED,
    RECONNECTING
}

class BridgeWebSocketClient {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS) // no timeout for WebSocket
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var webSocket: WebSocket? = null
    private var serverUrl: String? = null
    private var authToken: String? = null
    private var shouldReconnect = true
    private var reconnectAttempt = 0

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _messages = MutableSharedFlow<ServerMessage>(extraBufferCapacity = 100)
    val messages: SharedFlow<ServerMessage> = _messages

    fun connect(url: String, token: String?) {
        // Close existing connection before starting a new one
        webSocket?.close(1000, "Reconnecting")
        webSocket = null
        serverUrl = url
        authToken = token
        shouldReconnect = true
        reconnectAttempt = 0
        doConnect()
    }

    fun disconnect() {
        shouldReconnect = false
        webSocket?.close(1000, "User disconnect")
        webSocket = null
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    @Synchronized
    fun send(message: ClientMessage): Boolean {
        val ws = webSocket ?: return false
        val text = json.encodeToString(ClientMessage.serializer(), message)
        return ws.send(text)
    }

    // --- Convenience methods ---

    fun authenticate(token: String) {
        send(ClientMessage(type = "auth", token = token))
    }

    fun pair(code: String, deviceName: String) {
        send(ClientMessage(type = "pair", code = code, deviceName = deviceName))
    }

    fun listSessions() {
        send(ClientMessage(type = "list_sessions"))
    }

    fun createSession(cwd: String, prompt: String? = null) {
        send(ClientMessage(type = "create_session", cwd = cwd, prompt = prompt))
    }

    fun sendPrompt(sessionId: String, prompt: String): Boolean {
        return send(ClientMessage(type = "send_prompt", sessionId = sessionId, prompt = prompt))
    }

    fun approvePermission(approvalId: String, decision: String, reason: String? = null) {
        send(ClientMessage(type = "permission_response", id = approvalId, decision = decision, reason = reason))
    }

    fun dismissPermission(approvalId: String) {
        send(ClientMessage(type = "dismiss_permission", id = approvalId))
    }

    fun subscribe(sessionId: String) {
        send(ClientMessage(type = "subscribe", sessionId = sessionId))
    }

    fun stopSession(sessionId: String) {
        send(ClientMessage(type = "stop_session", sessionId = sessionId))
    }

    fun removeSession(sessionId: String) {
        send(ClientMessage(type = "remove_session", sessionId = sessionId))
    }

    fun registerPushToken(pushToken: String) {
        send(ClientMessage(type = "register_push_token", pushToken = pushToken))
    }

    fun setControlMode(mode: String) {
        send(ClientMessage(type = "set_control_mode", mode = mode))
    }

    fun addAutoRule(tool: String, action: String, pathPattern: String? = null) {
        send(ClientMessage(
            type = "add_auto_rule",
            rule = AutoApproveRuleInput(tool = tool, action = action, pathPattern = pathPattern)
        ))
    }

    fun removeAutoRule(ruleId: String) {
        send(ClientMessage(type = "remove_auto_rule", ruleId = ruleId))
    }

    fun listAutoRules() {
        send(ClientMessage(type = "list_auto_rules"))
    }

    // --- Internal ---

    private fun doConnect() {
        val url = serverUrl ?: return
        _connectionState.value = ConnectionState.CONNECTING

        val wsUrl = try {
            normalizeWebSocketUrl(url)
        } catch (e: Exception) {
            android.util.Log.e("BridgeWS", "Bad URL: $url", e)
            _connectionState.value = ConnectionState.DISCONNECTED
            scope.launch { _messages.emit(ServerMessage(type = "error", reason = "Invalid URL: ${e.message}")) }
            return
        }

        android.util.Log.d("BridgeWS", "Connecting to $wsUrl")

        val request = try {
            Request.Builder().url(wsUrl).build()
        } catch (e: Exception) {
            android.util.Log.e("BridgeWS", "Bad request URL: $wsUrl", e)
            _connectionState.value = ConnectionState.DISCONNECTED
            scope.launch { _messages.emit(ServerMessage(type = "error", reason = "Invalid URL: ${e.message}")) }
            return
        }
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                android.util.Log.d("BridgeWS", "WebSocket connected to $wsUrl")
                _connectionState.value = ConnectionState.CONNECTED
                reconnectAttempt = 0
                // Auto-authenticate if we have a token
                authToken?.let { authenticate(it) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = json.decodeFromString(ServerMessage.serializer(), text)
                    handleMessage(msg)
                    scope.launch { _messages.emit(msg) }
                } catch (e: Exception) {
                    // Ignore malformed messages
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connectionState.value = ConnectionState.DISCONNECTED
                scheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                android.util.Log.e("BridgeWS", "WebSocket failure: ${t.message}", t)
                _connectionState.value = ConnectionState.DISCONNECTED
                scope.launch { _messages.emit(ServerMessage(type = "error", reason = t.message ?: "Connection failed")) }
                scheduleReconnect()
            }
        })
    }

    private fun handleMessage(msg: ServerMessage) {
        when (msg.type) {
            "connected" -> _connectionState.value = ConnectionState.AUTHENTICATED
            "auth_ok" -> {
                authToken = msg.token
                _connectionState.value = ConnectionState.AUTHENTICATED
            }
            "auth_failed" -> _connectionState.value = ConnectionState.CONNECTED
        }
    }

    private fun scheduleReconnect() {
        if (!shouldReconnect) return
        _connectionState.value = ConnectionState.RECONNECTING
        reconnectAttempt++
        val delayMs = minOf(1000L * (1 shl minOf(reconnectAttempt, 5)), 30_000L)
        scope.launch {
            delay(delayMs)
            if (shouldReconnect) doConnect()
        }
    }

    private fun normalizeWebSocketUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().removeSuffix("/")
        return when {
            trimmed.startsWith("ws://") || trimmed.startsWith("wss://") ->
                if (trimmed.endsWith("/ws")) trimmed else "$trimmed/ws"
            trimmed.startsWith("http://") ->
                if (trimmed.endsWith("/ws")) "ws://" + trimmed.removePrefix("http://")
                else "ws://" + trimmed.removePrefix("http://") + "/ws"
            trimmed.startsWith("https://") ->
                if (trimmed.endsWith("/ws")) "wss://" + trimmed.removePrefix("https://")
                else "wss://" + trimmed.removePrefix("https://") + "/ws"
            else ->
                if (trimmed.endsWith("/ws")) "ws://$trimmed" else "ws://$trimmed/ws"
        }
    }
}
