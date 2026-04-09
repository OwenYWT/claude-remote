import { Router, type Request, type Response } from "express";
import { randomUUID } from "node:crypto";
import type { SessionStore } from "./session-store.js";
import type { ClaudeManager } from "./claude-manager.js";
import type { WsHandler } from "./ws-handler.js";
import type { NotificationService } from "./notification.js";
import type { BridgeRuntimeConfig } from "./config.js";
import type {
  HookPreToolUsePayload,
  HookPostToolUsePayload,
  HookStopPayload,
  OutputEvent,
  PermissionDecision,
} from "./types.js";

// Tools that are safe and don't need approval
const AUTO_ALLOW_TOOLS = new Set([
  "Read",
  "Glob",
  "Grep",
  "WebSearch",
  "WebFetch",
  "TaskList",
  "TaskGet",
  "TaskCreate",
  "TaskUpdate",
]);

export function createHookRouter(
  sessionStore: SessionStore,
  claudeManager: ClaudeManager,
  wsHandler: WsHandler,
  notificationService: NotificationService,
  config?: Pick<BridgeRuntimeConfig, "approvalTimeoutMs" | "hookSecret">
): Router {
  const router = Router();
  const approvalTimeoutMs = config?.approvalTimeoutMs ?? 5 * 60 * 1000;

  router.use((req, res, next) => {
    const hookSecret = config?.hookSecret;
    if (!hookSecret) {
      next();
      return;
    }

    const requestSecret =
      req.header("x-bridge-hook-secret") ??
      (typeof req.query.secret === "string" ? req.query.secret : null);

    if (requestSecret !== hookSecret) {
      res.status(401).json({
        hookSpecificOutput: {
          hookEventName: "PreToolUse",
          permissionDecision: "deny",
          permissionDecisionReason: "unauthorized",
        },
      });
      return;
    }

    next();
  });

  /**
   * Auto-register an external Claude Code session if we haven't seen it before.
   * Broadcasts updated session list to all connected clients.
   */
  function ensureSession(sessionId: string, cwd?: string): void {
    if (sessionId === "unknown") return;
    const isNew = claudeManager.registerExternalSession(sessionId, cwd);
    if (isNew) {
      console.log(`[Hooks] Auto-registered external session: ${sessionId}`);
      wsHandler.broadcast({
        type: "sessions",
        sessions: claudeManager.listSessions(),
      });
    }
  }

  /**
   * POST /hooks/pre-tool-use
   *
   * Claude Code calls this before executing a tool.
   * We can:
   *   - Return hookSpecificOutput with permissionDecision "allow" to skip terminal prompt
   *   - Return permissionDecision "deny" to block the tool
   *   - Hold the request and wait for user approval from Android
   */
  router.post("/pre-tool-use", async (req: Request, res: Response) => {
    const payload = req.body as HookPreToolUsePayload;
    const toolName = payload.tool_name ?? "unknown";
    const sessionId = payload.session_id ?? "unknown";

    ensureSession(sessionId, payload.cwd as string | undefined);

    // Auto-allow safe read-only tools
    if (AUTO_ALLOW_TOOLS.has(toolName)) {
      res.json(makePreToolAllow());
      return;
    }

    // No phone connected → pass through to terminal
    if (!wsHandler.hasConnectedClients()) {
      res.json({});
      return;
    }

    // AskUserQuestion: in monitor mode, let terminal handle silently.
    // In remote mode, hold request and let phone answer via updatedInput.
    if (toolName === "AskUserQuestion") {
      if (sessionStore.controlMode === "monitor") {
        res.json({});
        return;
      }

      const questionDesc = buildAskDescription(payload.tool_input);
      claudeManager.setSessionStatus(sessionId, "waiting_permission");

      const askApprovalId = randomUUID();
      const approvalPromise = new Promise<{ decision: PermissionDecision; reason?: string }>((resolve) => {
        sessionStore.addApproval({
          id: askApprovalId,
          sessionId,
          tool: toolName,
          input: payload.tool_input,
          description: `💬 ${questionDesc}`,
          timestamp: Date.now(),
          recoverable: true,
          resolve: (d, r) => resolve({ decision: d, reason: r }),
        });

        wsHandler.broadcastPermissionRequest(
          askApprovalId, sessionId, toolName, payload.tool_input,
          `💬 ${questionDesc}`, true
        );

        notificationService
          .sendNotification("Claude 等待输入", questionDesc, { type: "ask", sessionId })
          .catch(() => {});

        setTimeout(() => {
          if (sessionStore.getApproval(askApprovalId)) {
            sessionStore.resolveApproval(askApprovalId, "deny");
          }
        }, approvalTimeoutMs);
      });

      const result = await approvalPromise;
      claudeManager.setSessionStatus(sessionId, "running");

      if (result.decision === "allow" && result.reason) {
        // Phone answered the question — build updatedInput with answers
        res.json(makePreToolAllowWithAnswers(payload.tool_input, result.reason));
      } else if (result.decision === "deny") {
        res.json(makePreToolDeny(result.reason ?? "User denied from phone"));
      } else {
        res.json(makePreToolAllow());
      }
      return;
    }

    // Check auto-approve rules (user-configured from phone)
    const ruleDecision = sessionStore.matchRule(toolName, payload.tool_input);
    if (ruleDecision) {
      console.log(`[Rules] Auto-${ruleDecision}: ${toolName}`);
      if (ruleDecision === "allow") {
        res.json(makePreToolAllow());
      } else {
        res.json(makePreToolDeny(`Auto-rule: ${ruleDecision}`));
      }
      return;
    }

    const approvalId = randomUUID();
    const description = buildDescription(toolName, payload.tool_input);

    // Monitor mode: phone stays silent, terminal handles everything
    if (sessionStore.controlMode === "monitor") {
      res.json({});
      return;
    }

    // Remote control mode: hold request and wait for phone approval
    claudeManager.setSessionStatus(sessionId, "waiting_permission");

    // Create a promise that will be resolved when the user responds
    const approvalPromise = new Promise<{ decision: PermissionDecision; reason?: string }>((resolve) => {
      sessionStore.addApproval({
        id: approvalId,
        sessionId,
        tool: toolName,
        input: payload.tool_input,
        description,
        timestamp: Date.now(),
        recoverable: true,
        resolve: (d, r) => resolve({ decision: d, reason: r }),
      });

      // Timeout: auto-deny after approvalTimeoutMs
      setTimeout(() => {
        if (sessionStore.getApproval(approvalId)) {
          sessionStore.resolveApproval(approvalId, "deny");
        }
      }, approvalTimeoutMs);
    });

    // Push to Android via WebSocket
    wsHandler.broadcastPermissionRequest(
      approvalId,
      sessionId,
      toolName,
      payload.tool_input,
      description,
      true
    );

    // Push notification (for when app is backgrounded)
    notificationService
      .sendPermissionNotification(approvalId, sessionId, toolName, description)
      .catch(() => {
        /* FCM failures are non-fatal */
      });

    // Hold the HTTP response until user decides or timeout
    const result = await approvalPromise;

    // Update session status back
    claudeManager.setSessionStatus(sessionId, "running");

    if (result.decision === "allow") {
      res.json(makePreToolAllow());
    } else {
      res.json(makePreToolDeny(result.reason ?? "Denied from phone"));
    }
  });

  /**
   * POST /hooks/post-tool-use
   *
   * Forward tool result to WebSocket clients.
   */
  router.post("/post-tool-use", (req: Request, res: Response) => {
    const payload = req.body as HookPostToolUsePayload;
    const sessionId = payload.session_id ?? "unknown";

    ensureSession(sessionId, payload.cwd as string | undefined);

    // Forward tool use info with diff data for Edit/Write
    const toolName = payload.tool_name ?? "unknown";
    const input = payload.tool_input as Record<string, unknown> | undefined;
    const toolEvent: OutputEvent = {
      type: "tool_use",
      content: `Tool: ${toolName}`,
      timestamp: Date.now(),
      toolName,
      toolInput: payload.tool_input,
      filePath: (input?.file_path as string) ?? undefined,
      diff: (toolName === "Edit" && input)
        ? { oldStr: truncate(String(input.old_string ?? ""), 500), newStr: truncate(String(input.new_string ?? ""), 500) }
        : (toolName === "Write" && input)
          ? { newStr: truncate(String(input.content ?? ""), 500) }
          : undefined,
    };
    claudeManager.pushExternalOutput(sessionId, toolEvent);

    // Forward tool result if present
    if (payload.tool_result !== undefined) {
      const resultContent = typeof payload.tool_result === "string"
        ? payload.tool_result
        : JSON.stringify(payload.tool_result);
      const resultEvent: OutputEvent = {
        type: "tool_result",
        content: resultContent.slice(0, 2000),
        timestamp: Date.now(),
      };
      claudeManager.pushExternalOutput(sessionId, resultEvent);
    }

    res.json({});
  });

  /**
   * POST /hooks/notification
   */
  router.post("/notification", (req: Request, res: Response) => {
    const payload = req.body;
    const sessionId = payload.session_id ?? "unknown";

    ensureSession(sessionId, payload.cwd as string | undefined);

    const event: OutputEvent = {
      type: "system",
      content: payload.message ?? JSON.stringify(payload),
      timestamp: Date.now(),
    };
    claudeManager.pushExternalOutput(sessionId, event);
    res.json({});
  });

  /**
   * POST /hooks/stop
   */
  router.post("/stop", (req: Request, res: Response) => {
    const payload = req.body as HookStopPayload;
    const sessionId = payload.session_id ?? "unknown";

    ensureSession(sessionId);
    claudeManager.setSessionStatus(sessionId, "idle");

    wsHandler.broadcast({
      type: "session_status",
      sessionId,
      status: "idle",
    });

    // Push notification: Claude finished
    const summary = payload.last_assistant_message
      ? truncate(payload.last_assistant_message, 100)
      : "任务执行完毕";
    notificationService
      .sendNotification("Claude 已完成", summary, { type: "stop", sessionId })
      .catch(() => {});

    res.json({});
  });

  return router;
}

function buildDescription(toolName: string, input: unknown): string {
  if (!input || typeof input !== "object") {
    return `${toolName}`;
  }
  const obj = input as Record<string, unknown>;

  switch (toolName) {
    case "Bash":
      return `Run command: ${truncate(String(obj.command ?? ""), 200)}`;
    case "Edit":
      return `Edit file: ${obj.file_path ?? "unknown"}`;
    case "Write":
      return `Write file: ${obj.file_path ?? "unknown"}`;
    case "Agent":
      return `Launch agent: ${truncate(String(obj.description ?? obj.prompt ?? ""), 100)}`;
    default:
      return `${toolName}: ${truncate(JSON.stringify(input), 150)}`;
  }
}

function truncate(s: string, maxLen: number): string {
  return s.length > maxLen ? s.slice(0, maxLen) + "..." : s;
}

/**
 * Build a hookSpecificOutput response that tells Claude Code to ALLOW the tool
 * and skip the terminal permission prompt.
 */
function makePreToolAllow(reason?: string): Record<string, unknown> {
  const output: Record<string, unknown> = {
    hookEventName: "PreToolUse",
    permissionDecision: "allow",
  };
  if (reason) output.permissionDecisionReason = reason;
  return { hookSpecificOutput: output };
}

/**
 * Build a hookSpecificOutput response that tells Claude Code to DENY the tool.
 */
function makePreToolDeny(reason: string): Record<string, unknown> {
  return {
    hookSpecificOutput: {
      hookEventName: "PreToolUse",
      permissionDecision: "deny",
      permissionDecisionReason: reason,
    },
  };
}

/**
 * For AskUserQuestion: return "allow" + updatedInput with the user's answer.
 * Per Claude Code docs, updatedInput must include the original questions array
 * plus an `answers` object mapping question text → chosen answer.
 */
function makePreToolAllowWithAnswers(
  originalInput: unknown,
  answer: string
): Record<string, unknown> {
  const obj = (originalInput && typeof originalInput === "object")
    ? originalInput as Record<string, unknown>
    : {};
  const questions = obj.questions as Array<Record<string, unknown>> | undefined;

  // Build answers map: { "question text": "chosen answer" }
  const answers: Record<string, string> = {};
  if (questions) {
    for (const q of questions) {
      const questionText = q.question as string | undefined;
      if (questionText) {
        answers[questionText] = answer;
      }
    }
  }

  return {
    hookSpecificOutput: {
      hookEventName: "PreToolUse",
      permissionDecision: "allow",
      updatedInput: {
        ...obj,
        answers,
      },
    },
  };
}

function buildAskDescription(input: unknown): string {
  if (!input || typeof input !== "object") return "请在终端中回答问题";
  const obj = input as Record<string, unknown>;
  const questions = obj.questions as Array<Record<string, unknown>> | undefined;
  if (!questions || questions.length === 0) return "请在终端中回答问题";

  const parts: string[] = [];
  for (const q of questions) {
    const questionText = q.question as string | undefined;
    if (questionText) parts.push(questionText);
    const options = q.options as Array<Record<string, unknown>> | undefined;
    if (options) {
      for (const opt of options) {
        const label = opt.label as string | undefined;
        if (label) parts.push(`  · ${label}`);
      }
    }
  }
  return parts.length > 0 ? truncate(parts.join("\n"), 300) : "请在终端中回答问题";
}
