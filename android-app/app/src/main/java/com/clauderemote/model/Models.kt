package com.clauderemote.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// --- Token Usage ---

@Serializable
data class TokenUsage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val estimatedCostUsd: Double = 0.0
)

// --- Auto Approve Rule ---

@Serializable
data class AutoApproveRule(
    val id: String,
    val tool: String,
    val action: String, // "allow" or "deny"
    val pathPattern: String? = null,
    val enabled: Boolean = true
)

// --- Session ---

@Serializable
data class SessionInfo(
    val id: String,
    val cwd: String,
    val status: String, // running, idle, waiting_permission, stopped, error
    val createdAt: Long,
    val label: String? = null,
    val tokenUsage: TokenUsage? = null,
    val lastQuery: String? = null
)

// --- Output Event ---

@Serializable
data class OutputEvent(
    val type: String, // assistant, tool_use, tool_result, system, error, user
    val content: String,
    val timestamp: Long,
    val toolName: String? = null,
    val toolInput: JsonElement? = null,
    val filePath: String? = null,
    val diff: DiffInfo? = null
)

@Serializable
data class DiffInfo(
    val oldStr: String? = null,
    val newStr: String? = null
)

// --- Permission Request ---

@Serializable
data class PermissionRequest(
    val id: String,
    val sessionId: String,
    val tool: String,
    val input: JsonElement? = null,
    val description: String,
    val timestamp: Long,
    val recoverable: Boolean = true
)

// --- Server → Client messages ---

@Serializable
data class ServerMessage(
    val type: String,
    // auth
    val token: String? = null,
    val reason: String? = null,
    val serverVersion: String? = null,
    // sessions
    val sessions: List<SessionInfo>? = null,
    val pendingApprovals: List<PermissionRequest>? = null,
    // output
    val sessionId: String? = null,
    val event: OutputEvent? = null,
    // permission
    val id: String? = null,
    val tool: String? = null,
    val input: JsonElement? = null,
    val description: String? = null,
    val timestamp: Long? = null,
    val recoverable: Boolean? = null,
    // status
    val status: String? = null,
    // error
    val message: String? = null,
    // recent output
    val recentOutput: List<OutputEvent>? = null,
    // control mode
    val mode: String? = null,
    // auto rules
    val autoRules: List<AutoApproveRule>? = null,
    val rules: List<AutoApproveRule>? = null
)

// --- Client → Server messages ---

@Serializable
data class ClientMessage(
    val type: String,
    val token: String? = null,
    val code: String? = null,
    val deviceName: String? = null,
    val sessionId: String? = null,
    val prompt: String? = null,
    val cwd: String? = null,
    val id: String? = null,
    val decision: String? = null,
    val reason: String? = null,
    val pushToken: String? = null,
    val mode: String? = null,
    // auto rule fields
    val ruleId: String? = null,
    val rule: AutoApproveRuleInput? = null
)

@Serializable
data class AutoApproveRuleInput(
    val tool: String,
    val action: String,
    val pathPattern: String? = null,
    val enabled: Boolean = true
)
