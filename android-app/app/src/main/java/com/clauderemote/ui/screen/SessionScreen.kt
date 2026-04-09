package com.clauderemote.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clauderemote.model.OutputEvent
import com.clauderemote.model.PermissionRequest
import com.clauderemote.model.SessionInfo
import com.clauderemote.model.TokenUsage
import com.clauderemote.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private fun sessionStatusText(status: String): String = when (status) {
    "running" -> "运行中"
    "idle" -> "空闲"
    "waiting_permission" -> "等待审批"
    "stopped" -> "已停止"
    "error" -> "错误"
    else -> status
}

private fun sessionStatusColor(status: String): Color = when (status) {
    "running" -> StatusRunning
    "idle" -> StatusIdle
    "waiting_permission" -> StatusWaiting
    "stopped" -> StatusStopped
    "error" -> StatusError
    else -> StatusStopped
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(
    session: SessionInfo?,
    outputEvents: List<OutputEvent>,
    pendingPermissions: List<PermissionRequest>,
    sendError: String?,
    onSendPrompt: (String) -> Unit,
    onApprovePermission: (String, Boolean) -> Unit,
    onAnswerQuestion: (String, String) -> Unit,
    onDismissPermission: (String) -> Unit,
    onStopSession: () -> Unit,
    onClearSendError: () -> Unit,
    onBack: () -> Unit
) {
    var promptText by remember { mutableStateOf("") }
    var showCostDialog by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    // Show send error as snackbar
    LaunchedEffect(sendError) {
        if (sendError != null) {
            snackbarHostState.showSnackbar(sendError, duration = SnackbarDuration.Short)
            onClearSendError()
        }
    }

    val folder = session?.cwd?.split("/")?.lastOrNull { it.isNotEmpty() } ?: "会话"
    val status = session?.status ?: "unknown"
    val statusLabel = sessionStatusText(status)
    val statusClr = sessionStatusColor(status)

    val sessionPermCount = pendingPermissions.count { it.sessionId == session?.id }
    val listState = rememberLazyListState()

    Scaffold(
        modifier = Modifier.imePadding(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(folder, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = TextPrimary)
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(statusClr)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(statusLabel, fontSize = 12.sp, color = statusClr)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null,
                            tint = ClaudeOrange, modifier = Modifier.size(22.dp))
                    }
                },
                actions = {
                    if (session?.tokenUsage != null) {
                        TextButton(onClick = { showCostDialog = true }) {
                            Text(
                                "≈$${String.format("%.2f", session.tokenUsage.estimatedCostUsd)}",
                                fontSize = 12.sp, color = ClaudeOrange, fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    if (status == "running" || status == "waiting_permission") {
                        IconButton(onClick = onStopSession) {
                            Icon(Icons.Outlined.StopCircle, contentDescription = null, tint = StatusError, modifier = Modifier.size(22.dp))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = BgCard
                )
            )
        },
        bottomBar = {
            Column {
                // Input bar
                Surface(color = BgCard) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = Separator.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            OutlinedTextField(
                                value = promptText,
                                onValueChange = { promptText = it },
                                placeholder = {
                                    Text("输入指令...", fontSize = 14.sp, color = TextTertiary)
                                },
                                modifier = Modifier.weight(1f),
                                maxLines = 4,
                                shape = RoundedCornerShape(20.dp),
                                textStyle = LocalTextStyle.current.copy(
                                    fontSize = 14.sp,
                                    color = TextPrimary
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = BgPage,
                                    unfocusedContainerColor = BgPage,
                                    focusedBorderColor = Color.Transparent,
                                    unfocusedBorderColor = Color.Transparent,
                                    cursorColor = ClaudeOrange
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        if (promptText.isNotBlank()) {
                                            onSendPrompt(promptText)
                                            promptText = ""
                                        }
                                    }
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledIconButton(
                                onClick = {
                                    if (promptText.isNotBlank()) {
                                        onSendPrompt(promptText)
                                        promptText = ""
                                    }
                                },
                                enabled = promptText.isNotBlank(),
                                modifier = Modifier.size(44.dp),
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = ClaudeOrange,
                                    contentColor = Color.White,
                                    disabledContainerColor = ClaudeOrange.copy(alpha = 0.3f),
                                    disabledContentColor = Color.White.copy(alpha = 0.5f)
                                )
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        containerColor = BgPage
    ) { padding ->
        LazyColumn(
            state = listState,
            reverseLayout = true,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // reverseLayout = true: index 0 is at the BOTTOM.
            // Add items bottom-to-top: spacer, permissions, events (reversed), empty state.

            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Permission cards (near bottom)
            val sessionPerms = pendingPermissions.filter { it.sessionId == session?.id }
            if (sessionPerms.isNotEmpty()) {
                items(sessionPerms.asReversed(), key = { it.id }) { perm ->
                    PermissionCard(
                        permission = perm,
                        onApprove = { onApprovePermission(perm.id, true) },
                        onDeny = { onApprovePermission(perm.id, false) },
                        onDismiss = { onDismissPermission(perm.id) },
                        onAnswer = { answer -> onAnswerQuestion(perm.id, answer) }
                    )
                }
            }

            // Output events: newest first (bottom), oldest last (top)
            items(outputEvents.asReversed()) { event ->
                OutputLine(event)
            }

            if (outputEvents.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 80.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Outlined.Terminal, null,
                            tint = TextTertiary.copy(alpha = 0.3f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            "等待输出...",
                            color = TextTertiary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }

    if (showCostDialog && session?.tokenUsage != null) {
        val u = session.tokenUsage
        AlertDialog(
            onDismissRequest = { showCostDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = BgCard,
            title = { Text("Token 用量", fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CostRow("输入 Token", u.inputTokens, "$15/M")
                    CostRow("输出 Token", u.outputTokens, "$75/M")
                    CostRow("缓存读取", u.cacheReadTokens, "$1.5/M")
                    CostRow("缓存写入", u.cacheWriteTokens, "$18.75/M")
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = Separator.copy(alpha = 0.3f))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("估算费用", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)
                        Text("$${String.format("%.3f", u.estimatedCostUsd)}", fontWeight = FontWeight.Bold,
                            fontSize = 14.sp, color = ClaudeOrange, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCostDialog = false }) { Text("关闭", color = ClaudeOrange) }
            }
        )
    }
}

@Composable
fun OutputLine(event: OutputEvent) {
    when (event.type) {
        "user" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp),
                    color = UserBubbleBg,
                    modifier = Modifier.widthIn(max = 300.dp)
                ) {
                    Text(
                        text = event.content,
                        color = UserBubbleText,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
        "assistant" -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
                    color = AssistantBubbleBg,
                    modifier = Modifier.widthIn(max = 320.dp)
                ) {
                    Text(
                        text = event.content,
                        color = AssistantBubbleText,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
        "tool_use" -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = BgCard,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Build, null, tint = ToolUseColor, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = event.toolName ?: "tool",
                            color = ToolUseColor,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    // File path badge
                    if (event.filePath != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = ToolUseColor.copy(alpha = 0.08f)
                        ) {
                            Text(
                                text = event.filePath,
                                color = ToolUseColor,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    // Diff preview
                    if (event.diff != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = DiffBg
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                if (event.diff.oldStr != null) {
                                    for (line in event.diff.oldStr.lines().take(5)) {
                                        Text(
                                            text = "- $line",
                                            color = DiffRed,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp, lineHeight = 15.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (event.diff.newStr != null) {
                                    for (line in event.diff.newStr.lines().take(5)) {
                                        Text(
                                            text = "+ $line",
                                            color = DiffGreen,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp, lineHeight = 15.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    } else if (event.toolInput != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = event.toolInput.toString().take(500),
                            color = TextTertiary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        "tool_result" -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ToolResultColor.copy(alpha = 0.06f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp)) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = ToolResultColor, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = event.content,
                        color = TextSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        "error" -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ErrorColor.copy(alpha = 0.06f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp)) {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = ErrorColor, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = event.content,
                        color = ErrorColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }
        }
        "system" -> {
            Text(
                text = event.content,
                color = SystemColor,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
        else -> {
            Text(
                text = event.content,
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun CostRow(label: String, tokens: Long, price: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = TextSecondary)
        Row {
            Text(
                "${formatSessionTokens(tokens)} tokens",
                fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                color = TextTertiary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(price, fontSize = 11.sp, color = TextTertiary.copy(alpha = 0.6f))
        }
    }
}

private fun formatSessionTokens(tokens: Long): String = when {
    tokens >= 1_000_000 -> "${String.format("%.1f", tokens / 1_000_000.0)}M"
    tokens >= 1_000 -> "${String.format("%.1f", tokens / 1_000.0)}k"
    else -> "$tokens"
}

@Composable
fun PermissionCard(
    permission: PermissionRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    onDismiss: () -> Unit,
    onAnswer: (String) -> Unit = {}
) {
    val isAsk = permission.tool == "AskUserQuestion"
    val badgeColor = if (isAsk) Color(0xFF007AFF) else StatusWaiting

    // Parse question options from AskUserQuestion input
    val askQuestions = remember(permission.input) {
        if (!isAsk || permission.input == null) emptyList()
        else parseAskQuestions(permission.input.toString())
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = BgCard,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header badge
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = badgeColor.copy(alpha = 0.12f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (isAsk) Icons.Outlined.QuestionAnswer else Icons.Outlined.Shield,
                        null, tint = badgeColor, modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (isAsk) "Claude 提问" else "需要审批",
                        fontSize = 12.sp, color = badgeColor, fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            if (isAsk && askQuestions.isNotEmpty()) {
                // Show each question with selectable options
                for (q in askQuestions) {
                    Text(
                        q.question,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (opt in q.options) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = BgPage,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val answer = "The user selected: \"${opt.label}\""
                                        onAnswer(answer)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Outlined.RadioButtonUnchecked,
                                        null,
                                        tint = badgeColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            opt.label,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TextPrimary
                                        )
                                        if (opt.description.isNotEmpty()) {
                                            Text(
                                                opt.description,
                                                fontSize = 12.sp,
                                                color = TextTertiary,
                                                lineHeight = 16.sp
                                            )
                                        }
                                    }
                                    Icon(
                                        Icons.Default.ChevronRight,
                                        null,
                                        tint = TextTertiary.copy(alpha = 0.4f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            } else {
                // Normal tool permission — show description
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = BgPage
                ) {
                    Text(
                        text = if (permission.recoverable) {
                            permission.description
                        } else {
                            "此请求无法在手机端操作，请在终端处理。\n${permission.description}"
                        },
                        fontSize = 12.sp,
                        color = TextSecondary,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 17.sp,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp).fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))

                // Action buttons for non-AskUserQuestion
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (permission.recoverable) {
                        OutlinedButton(
                            onClick = onDeny,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusError),
                            border = androidx.compose.foundation.BorderStroke(1.dp, StatusError.copy(alpha = 0.3f))
                        ) { Text("拒绝", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                        Spacer(modifier = Modifier.width(10.dp))
                        Button(
                            onClick = onApprove,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StatusRunning, contentColor = Color.White)
                        ) { Text("允许", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    } else {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) { Text("关闭", fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

// --- AskUserQuestion parsing ---

private data class AskOption(val label: String, val description: String)
private data class AskQuestion(val question: String, val options: List<AskOption>)

private fun parseAskQuestions(inputJson: String): List<AskQuestion> {
    try {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val root = json.parseToJsonElement(inputJson)
        val questionsArr = root.jsonObject["questions"]?.jsonArray ?: return emptyList()
        return questionsArr.map { qElem ->
            val qObj = qElem.jsonObject
            val questionText = qObj["question"]?.jsonPrimitive?.content ?: ""
            val options = qObj["options"]?.jsonArray?.map { oElem ->
                val oObj = oElem.jsonObject
                AskOption(
                    label = oObj["label"]?.jsonPrimitive?.content ?: "",
                    description = oObj["description"]?.jsonPrimitive?.content ?: ""
                )
            } ?: emptyList()
            AskQuestion(question = questionText, options = options)
        }
    } catch (_: Exception) {
        return emptyList()
    }
}
