package com.clauderemote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import com.clauderemote.notification.NotificationRouter
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clauderemote.data.ConnectionState
import com.clauderemote.ui.screen.DashboardScreen
import com.clauderemote.ui.screen.PairScreen
import com.clauderemote.ui.screen.SessionScreen
import com.clauderemote.ui.screen.SettingsScreen
import com.clauderemote.ui.theme.ClaudeRemoteTheme
import com.clauderemote.viewmodel.AppViewModel

class MainActivity : ComponentActivity() {
    private val launchSessionId = mutableStateOf<String?>(null)
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        launchSessionId.value = intent.getStringExtra(NotificationRouter.EXTRA_SESSION_ID)
        requestNotificationPermissionIfNeeded()

        setContent {
            ClaudeRemoteTheme(darkTheme = false) {
                val viewModel: AppViewModel = viewModel()
                ClaudeRemoteNavHost(
                    viewModel = viewModel,
                    launchSessionId = launchSessionId.value,
                    onLaunchSessionConsumed = { launchSessionId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchSessionId.value = intent.getStringExtra(NotificationRouter.EXTRA_SESSION_ID)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return
        }

        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

sealed class Screen {
    data object Pair : Screen()
    data object Dashboard : Screen()
    data class Session(val sessionId: String) : Screen()
    data object Settings : Screen()
}

@Composable
fun ClaudeRemoteNavHost(
    viewModel: AppViewModel,
    launchSessionId: String?,
    onLaunchSessionConsumed: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()

    // Determine initial screen — persist across config changes
    val initialScreen = when {
        !viewModel.tokenStore.isPaired -> "pair"
        viewModel.tokenStore.currentSessionId != null -> "session:${viewModel.tokenStore.currentSessionId}"
        else -> "dashboard"
    }
    var screenKey by rememberSaveable { mutableStateOf(initialScreen) }
    val currentScreen: Screen = when {
        screenKey == "pair" -> Screen.Pair
        screenKey == "dashboard" -> Screen.Dashboard
        screenKey == "settings" -> Screen.Settings
        screenKey.startsWith("session:") -> Screen.Session(screenKey.removePrefix("session:"))
        else -> Screen.Dashboard
    }
    fun navigate(screen: Screen) {
        screenKey = when (screen) {
            is Screen.Pair -> "pair"
            is Screen.Dashboard -> "dashboard"
            is Screen.Settings -> "settings"
            is Screen.Session -> "session:${screen.sessionId}"
        }
    }

    // Navigate to dashboard once authenticated
    LaunchedEffect(connectionState) {
        if (connectionState == ConnectionState.AUTHENTICATED && currentScreen is Screen.Pair) {
            navigate(uiState.currentSessionId?.let { Screen.Session(it) } ?: Screen.Dashboard)
        }
    }

    LaunchedEffect(uiState.pairError) {
        if (uiState.pairError != null && !viewModel.tokenStore.isPaired) {
            navigate(Screen.Pair)
        }
    }

    LaunchedEffect(launchSessionId) {
        if (launchSessionId != null) {
            viewModel.openSession(launchSessionId)
            navigate(Screen.Session(launchSessionId))
            onLaunchSessionConsumed()
        }
    }

    when (val screen = currentScreen) {
        is Screen.Pair -> {
            PairScreen(
                connectionState = connectionState,
                pairError = uiState.pairError,
                lastServerUrl = uiState.serverUrl,
                onPair = { url, code -> viewModel.pair(url, code) }
            )
        }

        is Screen.Dashboard -> {
            DashboardScreen(
                sessions = uiState.sessions,
                pendingPermissions = uiState.pendingPermissions,
                connectionState = connectionState,
                controlMode = uiState.controlMode,
                onSessionClick = { sessionId ->
                    viewModel.selectSession(sessionId)
                    navigate(Screen.Session(sessionId))
                },
                onCreateSession = { cwd, prompt -> viewModel.createSession(cwd, prompt) },
                onApprovePermission = { id, allow -> viewModel.approvePermission(id, allow) },
                onDismissPermission = { id -> viewModel.dismissPermission(id) },
                onSetControlMode = { mode -> viewModel.setControlMode(mode) },
                onRefresh = { viewModel.refreshSessions() },
                onSettings = { navigate(Screen.Settings) },
                onRemoveSession = { sessionId -> viewModel.removeSession(sessionId) }
            )
        }

        is Screen.Session -> {
            BackHandler { navigate(Screen.Dashboard) }
            val session = uiState.sessions.find { it.id == screen.sessionId }
            SessionScreen(
                session = session,
                outputEvents = uiState.outputEvents,
                pendingPermissions = uiState.pendingPermissions,
                sendError = uiState.sendError,
                onSendPrompt = { viewModel.sendPrompt(it) },
                onApprovePermission = { id, allow -> viewModel.approvePermission(id, allow) },
                onAnswerQuestion = { id, answer -> viewModel.answerQuestion(id, answer) },
                onDismissPermission = { id -> viewModel.dismissPermission(id) },
                onStopSession = { viewModel.stopSession(screen.sessionId) },
                onClearSendError = { viewModel.clearSendError() },
                onBack = { navigate(Screen.Dashboard) }
            )
        }

        is Screen.Settings -> {
            BackHandler { navigate(Screen.Dashboard) }
            SettingsScreen(
                serverUrl = uiState.serverUrl,
                deviceName = uiState.deviceName,
                isPaired = viewModel.tokenStore.isPaired,
                currentSessionId = uiState.currentSessionId,
                pushConfigured = uiState.pushConfigured,
                pushToken = uiState.pushToken,
                autoApproveRules = uiState.autoApproveRules,
                onUpdateDeviceName = { viewModel.updateDeviceName(it) },
                onAddAutoRule = { tool, action, path -> viewModel.addAutoRule(tool, action, path) },
                onRemoveAutoRule = { id -> viewModel.removeAutoRule(id) },
                onUnpair = {
                    viewModel.unpair()
                    navigate(Screen.Pair)
                },
                onBack = { navigate(Screen.Dashboard) }
            )
        }
    }
}
