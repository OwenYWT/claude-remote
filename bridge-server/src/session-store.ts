import type { AutoApproveRule, PendingApproval, PermissionDecision } from "./types.js";
import type { FileStore } from "./persistence/file-store.js";
import { randomUUID } from "node:crypto";

export type ControlMode = "monitor" | "remote";

/**
 * Stores pending permission approvals for the hook ↔ WebSocket bridge.
 */
export class SessionStore {
  private _controlMode: ControlMode;

  get controlMode(): ControlMode {
    return this._controlMode;
  }

  set controlMode(mode: ControlMode) {
    this._controlMode = mode;
    this.store.setControlMode(mode);
  }

  constructor(private readonly store: FileStore) {
    this._controlMode = store.getControlMode();
    for (const approval of this.store.listPendingApprovals()) {
      this.pendingApprovals.set(approval.id, {
        ...approval,
        recoverable: false,
      });
    }
  }

  private pendingApprovals = new Map<string, PendingApproval>();

  // --- Pending Approvals ---

  addApproval(approval: PendingApproval): void {
    const normalized: PendingApproval = {
      ...approval,
      recoverable: true,
    };
    this.pendingApprovals.set(normalized.id, normalized);
    this.store.upsertPendingApproval({
      id: normalized.id,
      sessionId: normalized.sessionId,
      tool: normalized.tool,
      input: normalized.input,
      description: normalized.description,
      timestamp: normalized.timestamp,
    });
  }

  resolveApproval(
    approvalId: string,
    decision: PermissionDecision,
    reason?: string
  ): boolean {
    const approval = this.pendingApprovals.get(approvalId);
    if (!approval) return false;
    if (!approval.recoverable || !approval.resolve) {
      return false;
    }
    approval.resolve(decision, reason);
    this.pendingApprovals.delete(approvalId);
    this.store.removePendingApproval(approvalId);
    return true;
  }

  getApproval(approvalId: string): PendingApproval | undefined {
    return this.pendingApprovals.get(approvalId);
  }

  getPendingApprovals(): PendingApproval[] {
    return Array.from(this.pendingApprovals.values());
  }

  getPendingApprovalsForSession(sessionId: string): PendingApproval[] {
    return Array.from(this.pendingApprovals.values()).filter(
      (a) => a.sessionId === sessionId
    );
  }

  /**
   * Resolve and remove all pending approvals for a session (e.g. on session removal).
   * Returns the number of approvals cleaned up.
   */
  resolveApprovalsForSession(sessionId: string, decision: PermissionDecision): number {
    let count = 0;
    for (const [id, approval] of this.pendingApprovals) {
      if (approval.sessionId === sessionId) {
        approval.resolve?.(decision);
        this.pendingApprovals.delete(id);
        this.store.removePendingApproval(id);
        count++;
      }
    }
    return count;
  }

  removeExpiredApprovals(maxAgeMs: number): number {
    const now = Date.now();
    let removed = 0;
    for (const [id, approval] of this.pendingApprovals) {
      if (now - approval.timestamp > maxAgeMs) {
        approval.resolve?.("deny");
        this.pendingApprovals.delete(id);
        this.store.removePendingApproval(id);
        removed++;
      }
    }
    return removed;
  }

  dismissApproval(approvalId: string): boolean {
    const approval = this.pendingApprovals.get(approvalId);
    if (!approval || approval.recoverable) {
      return false;
    }
    this.pendingApprovals.delete(approvalId);
    this.store.removePendingApproval(approvalId);
    return true;
  }

  // --- Connected devices (for FCM tokens) ---

  private deviceTokens = new Map<string, string>(); // deviceId → FCM token

  setDeviceToken(deviceId: string, fcmToken: string): void {
    this.deviceTokens.set(deviceId, fcmToken);
    this.store.setDeviceToken(deviceId, fcmToken);
  }

  getDeviceTokens(): string[] {
    return Array.from(
      new Set([...this.deviceTokens.values(), ...this.store.listDeviceTokens()])
    );
  }

  // --- Subscriptions: which clients are watching which sessions ---

  private subscriptions = new Map<string, Set<string>>(); // sessionId → Set<clientId>

  subscribe(clientId: string, sessionId: string): void {
    let subs = this.subscriptions.get(sessionId);
    if (!subs) {
      subs = new Set();
      this.subscriptions.set(sessionId, subs);
    }
    subs.add(clientId);
  }

  unsubscribe(clientId: string, sessionId: string): void {
    this.subscriptions.get(sessionId)?.delete(clientId);
  }

  unsubscribeAll(clientId: string): void {
    for (const subs of this.subscriptions.values()) {
      subs.delete(clientId);
    }
  }

  getSubscribers(sessionId: string): Set<string> {
    return this.subscriptions.get(sessionId) ?? new Set();
  }

  // --- Auto Approve Rules ---

  addAutoRule(rule: Omit<AutoApproveRule, "id">): AutoApproveRule {
    const full: AutoApproveRule = { ...rule, id: randomUUID() };
    this.store.addAutoApproveRule(full);
    return full;
  }

  removeAutoRule(ruleId: string): boolean {
    return this.store.removeAutoApproveRule(ruleId);
  }

  listAutoRules(): AutoApproveRule[] {
    return this.store.listAutoApproveRules();
  }

  /**
   * Check if a tool invocation matches any auto-approve rule.
   * Returns the rule's action if matched, or null if no match.
   */
  matchRule(toolName: string, toolInput: unknown): "allow" | "deny" | null {
    const rules = this.store.listAutoApproveRules();
    for (const rule of rules) {
      if (!rule.enabled) continue;
      // Check tool name match
      if (rule.tool !== "*" && rule.tool !== toolName) continue;
      // Check path pattern if specified
      if (rule.pathPattern) {
        const filePath = extractFilePath(toolInput);
        if (!filePath || !simpleGlobMatch(rule.pathPattern, filePath)) continue;
      }
      return rule.action;
    }
    return null;
  }
}

function extractFilePath(input: unknown): string | null {
  if (!input || typeof input !== "object") return null;
  const obj = input as Record<string, unknown>;
  if (typeof obj.file_path === "string") return obj.file_path;
  if (typeof obj.path === "string") return obj.path;
  if (typeof obj.command === "string") return null; // Bash commands don't have a simple path
  return null;
}

/**
 * Simple glob matching: supports * and ** wildcards.
 * e.g. "src/*.ts" matches "src/foo.ts" but not "src/sub/foo.ts"
 * e.g. "src/**" matches "src/foo.ts" and "src/sub/foo.ts"
 */
function simpleGlobMatch(pattern: string, path: string): boolean {
  try {
    const regex = pattern
      .replace(/[.+^${}()|[\]\\]/g, "\\$&") // escape regex special chars first
      .replace(/\*\*/g, "<<GLOBSTAR>>")
      .replace(/\*/g, "[^/]*")
      .replace(/<<GLOBSTAR>>/g, ".*")
      .replace(/\?/g, "[^/]");
    return new RegExp(`^${regex}$`).test(path);
  } catch {
    return false;
  }
}
