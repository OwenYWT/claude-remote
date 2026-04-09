// ============================================================
// Claude Code Remote Control — Shared Types
// ============================================================

// --- Claude Code Stream JSON Events ---

export interface ClaudeStreamEvent {
  type: string;
  subtype?: string;
  // assistant message
  content_block?: {
    type: string;
    text?: string;
    name?: string;   // tool name for tool_use
    id?: string;
    input?: unknown;
  };
  delta?: {
    type: string;
    text?: string;
    partial_json?: string;
  };
  // tool result
  content?: unknown;
  tool_use_id?: string;
  // metadata
  session_id?: string;
  message?: unknown;
  // raw passthrough
  [key: string]: unknown;
}

// --- Token Usage & Cost ---

export interface TokenUsage {
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  cacheWriteTokens: number;
  estimatedCostUsd: number;
}

// --- Auto Approve Rules ---

export interface AutoApproveRule {
  id: string;
  tool: string;           // tool name, or "*" for all
  action: "allow" | "deny";
  pathPattern?: string;   // optional glob for file_path matching
  enabled: boolean;
}

// --- Session ---

export type SessionStatus =
  | "running"
  | "idle"
  | "waiting_permission"
  | "stopped"
  | "error";

export interface SessionInfo {
  id: string;
  cwd: string;
  status: SessionStatus;
  createdAt: number;
  label?: string;
  tokenUsage?: TokenUsage;
  lastQuery?: string;
}

export interface OutputEvent {
  type: "assistant" | "tool_use" | "tool_result" | "system" | "error" | "user";
  content: string;
  timestamp: number;
  toolName?: string;
  toolInput?: unknown;
  filePath?: string;
  diff?: { oldStr?: string; newStr?: string };
}

// --- Permission ---

export interface PendingApproval {
  id: string;
  sessionId: string;
  tool: string;
  input: unknown;
  description: string;
  timestamp: number;
  recoverable: boolean;
  resolve?: (decision: PermissionDecision, reason?: string) => void;
}

export type PermissionDecision = "allow" | "deny" | "deny_with_message";

// --- WebSocket Protocol: Server → Client ---

export type ServerMessage =
  | { type: "connected"; serverVersion: string }
  | { type: "control_mode"; mode: "monitor" | "remote" }
  | {
      type: "hydration";
      sessions: SessionInfo[];
      pendingApprovals: Array<{
        id: string;
        sessionId: string;
        tool: string;
        input: unknown;
        description: string;
        timestamp: number;
        recoverable: boolean;
      }>;
      autoRules: AutoApproveRule[];
    }
  | { type: "sessions"; sessions: SessionInfo[] }
  | { type: "output"; sessionId: string; event: OutputEvent }
  | {
      type: "permission_request";
      id: string;
      sessionId: string;
      tool: string;
      input: unknown;
      description: string;
      timestamp: number;
      recoverable: boolean;
    }
  | { type: "session_status"; sessionId: string; status: SessionStatus }
  | { type: "auto_rules"; rules: AutoApproveRule[] }
  | { type: "error"; message: string }
  | { type: "auth_required" }
  | { type: "auth_ok"; token: string }
  | { type: "auth_failed"; reason: string }
  | { type: "pong" };

// --- WebSocket Protocol: Client → Server ---

export type ClientMessage =
  | { type: "auth"; token: string }
  | { type: "pair"; code: string; deviceName: string }
  | { type: "register_push_token"; pushToken: string }
  | { type: "list_sessions" }
  | { type: "create_session"; cwd: string; prompt?: string }
  | { type: "send_prompt"; sessionId: string; prompt: string }
  | { type: "permission_response"; id: string; decision: PermissionDecision; reason?: string }
  | { type: "dismiss_permission"; id: string }
  | { type: "stop_session"; sessionId: string }
  | { type: "remove_session"; sessionId: string }
  | { type: "set_control_mode"; mode: "monitor" | "remote" }
  | { type: "subscribe"; sessionId: string }
  | { type: "unsubscribe"; sessionId: string }
  | { type: "add_auto_rule"; rule: Omit<AutoApproveRule, "id"> }
  | { type: "remove_auto_rule"; ruleId: string }
  | { type: "list_auto_rules" }
  | { type: "ping" };

// --- Hook Payloads (from Claude Code) ---

export interface HookPreToolUsePayload {
  session_id?: string;
  tool_name: string;
  tool_input: unknown;
  [key: string]: unknown;
}

export interface HookPostToolUsePayload {
  session_id?: string;
  tool_name: string;
  tool_input: unknown;
  tool_result?: unknown;
  [key: string]: unknown;
}

export interface HookStopPayload {
  session_id?: string;
  last_assistant_message?: string;
  [key: string]: unknown;
}

// --- Hook Responses ---

export interface HookPreToolUseResponse {
  decision?: PermissionDecision;
  reason?: string;
}

// --- Config ---

export interface BridgeConfig {
  port: number;
  host: string;
  jwtSecret: string;
  pairCode: string;
  outputBufferSize: number;      // max events per session to buffer
  approvalTimeoutMs: number;     // how long to hold hook request
  fcm?: {
    serviceAccountPath: string;
    deviceTokens: string[];
  };
}
