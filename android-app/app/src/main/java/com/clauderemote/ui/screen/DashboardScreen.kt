package com.clauderemote.ui.screen

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clauderemote.data.ConnectionState
import com.clauderemote.model.PermissionRequest
import com.clauderemote.model.SessionInfo
import com.clauderemote.ui.theme.*

private fun statusText(status: String): String = when (status) {
    "running" -> "运行中"
    "idle" -> "空闲"
    "waiting_permission" -> "等待审批"
    "stopped" -> "已停止"
    "error" -> "错误"
    else -> status
}

private fun statusColor(status: String): Color = when (status) {
    "running" -> StatusRunning
    "idle" -> StatusIdle
    "waiting_permission" -> StatusWaiting
    "stopped" -> StatusStopped
    "error" -> StatusError
    else -> StatusStopped
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    sessions: List<SessionInfo>,
    pendingPermissions: List<PermissionRequest>,
    connectionState: ConnectionState,
    controlMode: String,
    onSessionClick: (String) -> Unit,
    onCreateSession: (String, String?) -> Unit,
    onApprovePermission: (String, Boolean) -> Unit,
    onDismissPermission: (String) -> Unit,
    onSetControlMode: (String) -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onRemoveSession: (String) -> Unit = {}
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf<SessionInfo?>(null) }

    // Sort: sessions with pending permissions first, then by creation time descending
    val sortedSessions = remember(sessions, pendingPermissions) {
        sessions.sortedWith(compareByDescending<SessionInfo> { s ->
            pendingPermissions.count { it.sessionId == s.id }
        }.thenByDescending { it.createdAt })
    }

    val (connColor, connLabel) = when (connectionState) {
        ConnectionState.AUTHENTICATED -> StatusRunning to "已连接"
        ConnectionState.CONNECTED -> StatusWaiting to "认证中"
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> StatusWaiting to "连接中"
        ConnectionState.DISCONNECTED -> StatusError to "已断开"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("Claude 控制台", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                },
                actions = {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = connColor.copy(alpha = 0.1f),
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(connColor)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(connLabel, fontSize = 11.sp, color = connColor, fontWeight = FontWeight.Medium)
                        }
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, tint = TextTertiary, modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = null, tint = TextTertiary, modifier = Modifier.size(22.dp))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgCard
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = ClaudeOrange,
                contentColor = Color.White,
                shape = CircleShape
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
            }
        },
        containerColor = BgPage
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Reconnect banner
            if (connectionState == ConnectionState.DISCONNECTED || connectionState == ConnectionState.RECONNECTING) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StatusWaiting.copy(alpha = 0.08f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.WifiOff, null, tint = StatusWaiting, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                if (connectionState == ConnectionState.RECONNECTING) "正在重新连接..."
                                else "服务器已断开，会话列表可能已过期",
                                fontSize = 13.sp, color = StatusWaiting
                            )
                        }
                    }
                }
            }

            // Control mode toggle
            item {
                val isRemote = controlMode == "remote"
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BgCard,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (isRemote) Icons.Outlined.PhonelinkRing else Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = if (isRemote) ClaudeOrange else TextTertiary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (isRemote) "远程控制" else "监控模式",
                                fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = TextPrimary
                            )
                            Text(
                                if (isRemote) "手机审批权限，终端等待" else "终端正常审批，手机仅查看",
                                fontSize = 12.sp, color = TextTertiary
                            )
                        }
                        Switch(
                            checked = isRemote,
                            onCheckedChange = { onSetControlMode(if (it) "remote" else "monitor") },
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = ClaudeOrange,
                                checkedThumbColor = Color.White,
                                uncheckedTrackColor = BgSecondary,
                                uncheckedThumbColor = Color.White
                            )
                        )
                    }
                }
            }

            // Sessions
            item {
                Text("会话列表", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextTertiary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp))
            }

            if (sortedSessions.isEmpty()) {
                item {
                    Surface(shape = RoundedCornerShape(12.dp), color = BgCard, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Outlined.Terminal, null,
                                tint = TextTertiary.copy(alpha = 0.3f),
                                modifier = Modifier.size(40.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("暂无会话", fontSize = 14.sp, color = TextTertiary)
                            Text("点击右下角 + 创建新会话", fontSize = 12.sp,
                                color = TextTertiary.copy(alpha = 0.6f))
                        }
                    }
                }
            } else {
                items(sortedSessions, key = { it.id }) { session ->
                    val dismissState = rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            if (value == SwipeToDismissBoxValue.EndToStart) {
                                showDeleteDialog = session
                                false // Don't dismiss yet, show confirm dialog
                            } else false
                        }
                    )
                    SwipeToDismissBox(
                        state = dismissState,
                        backgroundContent = {
                            val color by animateColorAsState(
                                when (dismissState.targetValue) {
                                    SwipeToDismissBoxValue.EndToStart -> StatusError
                                    else -> Color.Transparent
                                }, label = "swipeBg"
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(color)
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                if (dismissState.targetValue == SwipeToDismissBoxValue.EndToStart) {
                                    Icon(Icons.Default.Delete, null, tint = Color.White)
                                }
                            }
                        },
                        enableDismissFromStartToEnd = false,
                        enableDismissFromEndToStart = true
                    ) {
                        SessionCard(
                            session = session,
                            pendingCount = pendingPermissions.count { it.sessionId == session.id },
                            onClick = { onSessionClick(session.id) }
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }

    // Delete confirmation dialog
    showDeleteDialog?.let { session ->
        val folder = session.cwd.split("/").lastOrNull { it.isNotEmpty() } ?: session.cwd
        AlertDialog(
            onDismissRequest = { showDeleteDialog = null },
            shape = RoundedCornerShape(20.dp),
            containerColor = BgCard,
            title = { Text("删除会话", fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                Text(
                    "确定删除会话「${folder}」(${session.id.take(8)})？\n此操作不可撤销。",
                    fontSize = 14.sp, color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveSession(session.id)
                        showDeleteDialog = null
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = Color.White)
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) {
                    Text("取消", color = TextTertiary)
                }
            }
        )
    }

    if (showCreateDialog) {
        var cwd by remember { mutableStateOf("~") }
        var showAdvanced by remember { mutableStateOf(false) }
        var initialPrompt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = BgCard,
            title = { Text("新建会话", fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = initialPrompt, onValueChange = { initialPrompt = it },
                        label = { Text("让 Claude 做什么？") },
                        placeholder = { Text("例如：列出当前目录的文件") },
                        minLines = 3, maxLines = 5,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ClaudeOrange,
                            unfocusedBorderColor = Separator,
                            cursorColor = ClaudeOrange,
                            focusedLabelColor = ClaudeOrange
                        )
                    )
                    TextButton(onClick = { showAdvanced = !showAdvanced }) {
                        Text(if (showAdvanced) "收起选项" else "高级选项", fontSize = 13.sp, color = ClaudeOrange)
                    }
                    if (showAdvanced) {
                        OutlinedTextField(
                            value = cwd, onValueChange = { cwd = it },
                            label = { Text("工作目录") },
                            placeholder = { Text("/Users/you/project") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ClaudeOrange,
                                unfocusedBorderColor = Separator,
                                cursorColor = ClaudeOrange,
                                focusedLabelColor = ClaudeOrange
                            )
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onCreateSession(cwd, initialPrompt.takeIf { it.isNotBlank() }); showCreateDialog = false },
                    enabled = initialPrompt.isNotBlank(), shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeOrange, contentColor = Color.White)
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("取消", color = TextTertiary) } }
        )
    }
}

@Composable
fun SessionCard(session: SessionInfo, pendingCount: Int, onClick: () -> Unit) {
    val color = statusColor(session.status)
    val label = statusText(session.status)
    val folder = session.cwd.split("/").lastOrNull { it.isNotEmpty() } ?: session.cwd

    Surface(
        shape = RoundedCornerShape(12.dp), color = BgCard,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            // Status icon
            Surface(shape = RoundedCornerShape(10.dp), color = color.copy(alpha = 0.1f), modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Terminal, null, tint = color, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(folder, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextPrimary)
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(color))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(label, fontSize = 12.sp, color = color)
                    Text("  ${session.id.take(8)}", fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = TextTertiary.copy(alpha = 0.6f))
                }
                if (session.lastQuery != null) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        session.lastQuery,
                        fontSize = 12.sp,
                        color = TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (session.tokenUsage != null) {
                    val u = session.tokenUsage
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        "↑${formatTokens(u.inputTokens)} ↓${formatTokens(u.outputTokens)}  ≈$${String.format("%.2f", u.estimatedCostUsd)}",
                        fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = TextTertiary.copy(alpha = 0.6f)
                    )
                }
            }
            if (pendingCount > 0) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = StatusWaiting.copy(alpha = 0.12f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Shield, null, tint = StatusWaiting, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("待审批", fontSize = 11.sp, color = StatusWaiting, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
            }
            Icon(Icons.Default.ChevronRight, null, tint = TextTertiary.copy(alpha = 0.4f),
                modifier = Modifier.size(20.dp))
        }
    }
}

private fun formatTokens(tokens: Long): String = when {
    tokens >= 1_000_000 -> "${tokens / 1_000_000}.${(tokens % 1_000_000) / 100_000}M"
    tokens >= 1_000 -> "${tokens / 1_000}.${(tokens % 1_000) / 100}k"
    else -> "$tokens"
}

