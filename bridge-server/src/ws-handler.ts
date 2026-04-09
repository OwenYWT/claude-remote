import { WebSocketServer, WebSocket } from "ws";
import type { Server as HttpServer } from "node:http";
import { randomUUID } from "node:crypto";
import type { AuthManager, AuthPayload } from "./auth.js";
import type { ClaudeManager } from "./claude-manager.js";
import type { SessionStore } from "./session-store.js";
import type {
  ClientMessage,
  ServerMessage,
  OutputEvent,
  SessionStatus,
} from "./types.js";

interface ConnectedClient {
  id: string;
  ws: WebSocket;
  auth: AuthPayload | null;
  subscribedSession: string | null;
}

export class WsHandler {
  private wss: WebSocketServer;
  private clients = new Map<string, ConnectedClient>();

  constructor(
    private server: HttpServer,
    private authManager: AuthManager,
    private claudeManager: ClaudeManager,
    private sessionStore: SessionStore
  ) {
    this.wss = new WebSocketServer({ server, path: "/ws" });
    this.setupEvents();
    this.setupClaudeEvents();
  }

  /** Check if any authenticated phone clients are connected */
  hasConnectedClients(): boolean {
    for (const client of this.clients.values()) {
      if (client.auth) return true;
    }
    return false;
  }

  /** Send a message to all authenticated clients */
  broadcast(msg: ServerMessage): void {
    for (const client of this.clients.values()) {
      if (client.auth) {
        this.send(client, msg);
      }
    }
  }

  /** Send a message to clients subscribed to a specific session */
  broadcastToSession(sessionId: string, msg: ServerMessage): void {
    const subscribers = this.sessionStore.getSubscribers(sessionId);
    for (const clientId of subscribers) {
      const client = this.clients.get(clientId);
      if (client?.auth) {
        this.send(client, msg);
      }
    }
  }

  /** Send a permission request to all authenticated clients */
  broadcastPermissionRequest(
    id: string,
    sessionId: string,
    tool: string,
    input: unknown,
    description: string,
    recoverable = true
  ): void {
    this.broadcast({
      type: "permission_request",
      id,
      sessionId,
      tool,
      input,
      description,
      timestamp: Date.now(),
      recoverable,
    });
  }

  private setupEvents(): void {
    this.wss.on("connection", (ws) => {
      const clientId = randomUUID();
      const client: ConnectedClient = {
        id: clientId,
        ws,
        auth: null,
        subscribedSession: null,
      };
      this.clients.set(clientId, client);

      // Require authentication
      this.send(client, { type: "auth_required" });

      ws.on("message", (data) => {
        try {
          const msg: ClientMessage = JSON.parse(data.toString());
          this.handleMessage(client, msg);
        } catch {
          this.send(client, { type: "error", message: "Invalid JSON" });
        }
      });

      ws.on("close", () => {
        this.sessionStore.unsubscribeAll(clientId);
        this.clients.delete(clientId);
      });

      ws.on("error", () => {
        this.sessionStore.unsubscribeAll(clientId);
        this.clients.delete(clientId);
      });
    });
  }

  private setupClaudeEvents(): void {
    // Forward output events to subscribed clients
    this.claudeManager.on(
      "output",
      (sessionId: string, event: OutputEvent) => {
        this.broadcastToSession(sessionId, {
          type: "output",
          sessionId,
          event,
        });
      }
    );

    // Forward status changes to all authenticated clients
    this.claudeManager.on(
      "status",
      (sessionId: string, status: SessionStatus) => {
        this.broadcast({
          type: "session_status",
          sessionId,
          status,
        });
      }
    );

    // Broadcast updated sessions when lastQuery changes (external sessions)
    this.claudeManager.on("session_updated", () => {
      this.broadcast({
        type: "sessions",
        sessions: this.claudeManager.listSessions(),
      });
    });
  }

  private handleMessage(client: ConnectedClient, msg: ClientMessage): void {
    // --- Auth messages (always allowed) ---
    if (msg.type === "pair") {
      const token = this.authManager.pair(msg.code, msg.deviceName);
      if (token) {
        client.auth = this.authManager.verify(token);
        this.send(client, { type: "auth_ok", token });
        this.send(client, {
          type: "connected",
          serverVersion: "0.1.0",
        });
        this.sendHydration(client);
      } else {
        this.send(client, {
          type: "auth_failed",
          reason: "Invalid pair code",
        });
      }
      return;
    }

    if (msg.type === "auth") {
      const payload = this.authManager.verify(msg.token);
      if (payload) {
        client.auth = payload;
        this.send(client, {
          type: "connected",
          serverVersion: "0.1.0",
        });
        this.sendHydration(client);
      } else {
        this.send(client, {
          type: "auth_failed",
          reason: "Invalid or expired token",
        });
      }
      return;
    }

    if (msg.type === "ping") {
      this.send(client, { type: "pong" });
      return;
    }

    // --- All other messages require auth ---
    if (!client.auth) {
      this.send(client, { type: "auth_required" });
      return;
    }

    switch (msg.type) {
      case "register_push_token":
        this.sessionStore.setDeviceToken(client.auth.deviceId, msg.pushToken);
        break;

      case "list_sessions":
        this.send(client, {
          type: "sessions",
          sessions: this.claudeManager.listSessions(),
        });
        break;

      case "create_session":
        try {
          const session = this.claudeManager.createSession(
            msg.cwd,
            msg.prompt
          );
          // Auto-subscribe the creator
          this.sessionStore.subscribe(client.id, session.id);
          client.subscribedSession = session.id;
          this.send(client, {
            type: "sessions",
            sessions: this.claudeManager.listSessions(),
          });
        } catch (err: unknown) {
          this.send(client, {
            type: "error",
            message: `Failed to create session: ${err instanceof Error ? err.message : String(err)}`,
          });
        }
        break;

      case "send_prompt":
        try {
          this.claudeManager.sendPrompt(msg.sessionId, msg.prompt);
          // Broadcast updated sessions so lastQuery refreshes on all clients
          this.broadcast({ type: "sessions", sessions: this.claudeManager.listSessions() });
        } catch (err: unknown) {
          this.send(client, {
            type: "error",
            message: `Failed to send prompt: ${err instanceof Error ? err.message : String(err)}`,
          });
        }
        break;

      case "permission_response":
        if (!this.sessionStore.resolveApproval(msg.id, msg.decision, msg.reason)) {
          this.send(client, {
            type: "error",
            message: `Approval ${msg.id} not found or already resolved`,
          });
        }
        break;

      case "dismiss_permission":
        if (!this.sessionStore.dismissApproval(msg.id)) {
          this.send(client, {
            type: "error",
            message: `Approval ${msg.id} not found or is still active`,
          });
        }
        break;

      case "stop_session":
        this.claudeManager.stopSession(msg.sessionId);
        break;

      case "remove_session":
        if (this.claudeManager.removeSession(msg.sessionId)) {
          // Clean up any pending approvals for this session
          this.sessionStore.resolveApprovalsForSession(msg.sessionId, "deny");
          console.log(`[Session] Removed: ${msg.sessionId.slice(0, 8)}...`);
          this.broadcast({ type: "sessions", sessions: this.claudeManager.listSessions() });
        }
        break;

      case "set_control_mode":
        this.sessionStore.controlMode = msg.mode;
        console.log(`[Mode] Control mode set to: ${msg.mode}`);
        this.broadcast({ type: "control_mode", mode: msg.mode });
        break;

      case "add_auto_rule": {
        const newRule = this.sessionStore.addAutoRule(msg.rule);
        console.log(`[Rules] Added rule: ${newRule.tool} → ${newRule.action}`);
        this.broadcast({ type: "auto_rules", rules: this.sessionStore.listAutoRules() });
        break;
      }

      case "remove_auto_rule":
        if (this.sessionStore.removeAutoRule(msg.ruleId)) {
          console.log(`[Rules] Removed rule: ${msg.ruleId}`);
        }
        this.broadcast({ type: "auto_rules", rules: this.sessionStore.listAutoRules() });
        break;

      case "list_auto_rules":
        this.send(client, { type: "auto_rules", rules: this.sessionStore.listAutoRules() });
        break;

      case "subscribe": {
        // Unsubscribe from previous
        if (client.subscribedSession) {
          this.sessionStore.unsubscribe(
            client.id,
            client.subscribedSession
          );
        }
        this.sessionStore.subscribe(client.id, msg.sessionId);
        client.subscribedSession = msg.sessionId;
        // Send buffered output
        const buffer = this.claudeManager.getOutputBuffer(msg.sessionId);
        for (const event of buffer) {
          this.send(client, {
            type: "output",
            sessionId: msg.sessionId,
            event,
          });
        }
        // Send pending approvals for this session
        const approvals =
          this.sessionStore.getPendingApprovalsForSession(msg.sessionId);
        for (const a of approvals) {
          this.send(client, {
            type: "permission_request",
            id: a.id,
            sessionId: a.sessionId,
            tool: a.tool,
            input: a.input,
            description: a.description,
            timestamp: a.timestamp,
            recoverable: a.recoverable,
          });
        }
        break;
      }

      case "unsubscribe":
        this.sessionStore.unsubscribe(client.id, msg.sessionId);
        if (client.subscribedSession === msg.sessionId) {
          client.subscribedSession = null;
        }
        break;

      default:
        this.send(client, {
          type: "error",
          message: `Unknown message type`,
        });
    }
  }

  private send(client: ConnectedClient, msg: ServerMessage): void {
    if (client.ws.readyState === WebSocket.OPEN) {
      client.ws.send(JSON.stringify(msg));
    }
  }

  private sendHydration(client: ConnectedClient): void {
    // Refresh session list from running Claude Code processes
    this.claudeManager.discoverSessions();

    this.send(client, {
      type: "control_mode",
      mode: this.sessionStore.controlMode,
    });
    this.send(client, {
      type: "hydration",
      sessions: this.claudeManager.listSessions(),
      pendingApprovals: this.sessionStore.getPendingApprovals().map((approval) => ({
        id: approval.id,
        sessionId: approval.sessionId,
        tool: approval.tool,
        input: approval.input,
        description: approval.description,
        timestamp: approval.timestamp,
        recoverable: approval.recoverable,
      })),
      autoRules: this.sessionStore.listAutoRules(),
    });
  }
}
