package com.clauderemote.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clauderemote.model.AutoApproveRule
import com.clauderemote.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    serverUrl: String,
    deviceName: String,
    isPaired: Boolean,
    currentSessionId: String?,
    pushConfigured: Boolean,
    pushToken: String?,
    autoApproveRules: List<AutoApproveRule>,
    onUpdateDeviceName: (String) -> Unit,
    onAddAutoRule: (String, String, String?) -> Unit,
    onRemoveAutoRule: (String) -> Unit,
    onUnpair: () -> Unit,
    onBack: () -> Unit
) {
    var showUnpairDialog by remember { mutableStateOf(false) }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var deviceNameDraft by remember(deviceName) { mutableStateOf(deviceName) }
    val pushStatus = when {
        !pushConfigured -> "未配置 Firebase"
        pushToken.isNullOrBlank() -> "已配置，等待 Token"
        else -> "已就绪"
    }
    val pushTokenPreview = pushToken?.let { token ->
        if (token.length <= 16) token else "${token.take(8)}...${token.takeLast(8)}"
    } ?: "无"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null,
                            tint = ClaudeOrange, modifier = Modifier.size(22.dp))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgCard
                )
            )
        },
        containerColor = BgPage
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Connection info
            SettingsSection(title = "连接信息", icon = Icons.Outlined.Lan) {
                SettingsRow("服务器", serverUrl.ifEmpty { "未设置" })
                SettingsRow("配对状态", if (isPaired) "已配对" else "未配对")
                SettingsRow("当前会话", currentSessionId?.take(12) ?: "无")
            }

            // Device
            SettingsSection(title = "设备", icon = Icons.Outlined.PhoneAndroid) {
                OutlinedTextField(
                    value = deviceNameDraft,
                    onValueChange = { deviceNameDraft = it },
                    label = { Text("设备名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = BgPage,
                        unfocusedContainerColor = BgPage,
                        focusedBorderColor = ClaudeOrange,
                        unfocusedBorderColor = Separator,
                        cursorColor = ClaudeOrange,
                        focusedLabelColor = ClaudeOrange
                    )
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { onUpdateDeviceName(deviceNameDraft.trim()) },
                    enabled = deviceNameDraft.trim().isNotEmpty() && deviceNameDraft.trim() != deviceName,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ClaudeOrange,
                        contentColor = Color.White,
                        disabledContainerColor = ClaudeOrange.copy(alpha = 0.3f),
                        disabledContentColor = Color.White.copy(alpha = 0.5f)
                    )
                ) {
                    Text("保存", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // Push notifications
            SettingsSection(title = "推送通知", icon = Icons.Outlined.Notifications) {
                SettingsRow("状态", pushStatus)
                SettingsRow("Token", pushTokenPreview, mono = true)
                if (!pushConfigured) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "添加 google-services.json 以启用 FCM 推送。",
                        fontSize = 12.sp,
                        color = TextTertiary,
                        lineHeight = 17.sp
                    )
                }
            }

            // Auto-approve rules
            SettingsSection(title = "自动审批规则", icon = Icons.Outlined.VerifiedUser) {
                if (autoApproveRules.isEmpty()) {
                    Text(
                        "未设置规则。添加规则后，匹配的工具调用将自动审批。",
                        fontSize = 12.sp,
                        color = TextTertiary,
                        lineHeight = 17.sp
                    )
                } else {
                    for (rule in autoApproveRules) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (rule.action == "allow") StatusRunning.copy(alpha = 0.1f) else StatusError.copy(alpha = 0.1f)
                            ) {
                                Text(
                                    if (rule.action == "allow") "允许" else "拒绝",
                                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = if (rule.action == "allow") StatusRunning else StatusError,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rule.tool, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = TextPrimary)
                                if (rule.pathPattern != null) {
                                    Text(rule.pathPattern, fontSize = 11.sp,
                                        color = TextTertiary,
                                        fontFamily = FontFamily.Monospace)
                                }
                            }
                            IconButton(
                                onClick = { onRemoveAutoRule(rule.id) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.Close, null, tint = StatusError.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { showAddRuleDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ClaudeOrange),
                    border = androidx.compose.foundation.BorderStroke(1.dp, ClaudeOrange.copy(alpha = 0.3f))
                ) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("添加规则", fontSize = 13.sp)
                }
            }

            // Disconnect button
            if (isPaired) {
                OutlinedButton(
                    onClick = { showUnpairDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                    border = androidx.compose.foundation.BorderStroke(1.dp, StatusError.copy(alpha = 0.3f))
                ) {
                    Icon(Icons.Outlined.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("断开连接", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            // About
            SettingsSection(title = "关于", icon = Icons.Outlined.Info) {
                Text(
                    "Claude Code 远程控制 v0.1.0",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "通过手机远程监控和控制 Mac 上的 Claude Code 会话。",
                    fontSize = 12.sp,
                    color = TextTertiary,
                    lineHeight = 17.sp
                )
            }
        }
    }

    if (showUnpairDialog) {
        AlertDialog(
            onDismissRequest = { showUnpairDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = BgCard,
            title = { Text("确认断开？", fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                Text(
                    "将清除配对信息，需要重新输入配对码才能连接。",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUnpair()
                        showUnpairDialog = false
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = Color.White)
                ) { Text("断开") }
            },
            dismissButton = {
                TextButton(onClick = { showUnpairDialog = false }) { Text("取消", color = TextTertiary) }
            }
        )
    }

    if (showAddRuleDialog) {
        val toolOptions = listOf("Bash", "Edit", "Write", "Agent", "NotebookEdit", "*")
        var selectedTool by remember { mutableStateOf("Bash") }
        var selectedAction by remember { mutableStateOf("allow") }
        var pathPattern by remember { mutableStateOf("") }
        var expanded by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddRuleDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = BgCard,
            title = { Text("添加审批规则", fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Tool selector
                    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                        OutlinedTextField(
                            value = if (selectedTool == "*") "所有工具" else selectedTool,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("工具") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ClaudeOrange,
                                unfocusedBorderColor = Separator,
                                focusedLabelColor = ClaudeOrange
                            )
                        )
                        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            for (tool in toolOptions) {
                                DropdownMenuItem(
                                    text = { Text(if (tool == "*") "所有工具 (*)" else tool, color = TextPrimary) },
                                    onClick = { selectedTool = tool; expanded = false }
                                )
                            }
                        }
                    }
                    // Action toggle
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("动作：", fontSize = 14.sp, color = TextPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        FilterChip(
                            selected = selectedAction == "allow",
                            onClick = { selectedAction = "allow" },
                            label = { Text("允许") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StatusRunning.copy(alpha = 0.12f),
                                selectedLabelColor = StatusRunning
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        FilterChip(
                            selected = selectedAction == "deny",
                            onClick = { selectedAction = "deny" },
                            label = { Text("拒绝") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StatusError.copy(alpha = 0.12f),
                                selectedLabelColor = StatusError
                            )
                        )
                    }
                    // Path pattern (optional)
                    OutlinedTextField(
                        value = pathPattern,
                        onValueChange = { pathPattern = it },
                        label = { Text("路径匹配（可选）") },
                        placeholder = { Text("例如 src/**/*.ts") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ClaudeOrange,
                            unfocusedBorderColor = Separator,
                            cursorColor = ClaudeOrange,
                            focusedLabelColor = ClaudeOrange
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddAutoRule(selectedTool, selectedAction, pathPattern.takeIf { it.isNotBlank() })
                        showAddRuleDialog = false
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ClaudeOrange, contentColor = Color.White)
                ) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRuleDialog = false }) { Text("取消", color = TextTertiary) }
            }
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        // Section header (iOS-style)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
        ) {
            Icon(icon, null, tint = ClaudeOrange, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = TextTertiary)
        }
        // Card
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = BgCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsRow(label: String, value: String, mono: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = TextSecondary)
        Text(
            value, fontSize = 13.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            color = TextPrimary
        )
    }
}
