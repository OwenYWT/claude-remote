import {
  existsSync,
  mkdirSync,
  readFileSync,
  renameSync,
  writeFileSync,
} from "node:fs";
import { dirname } from "node:path";
import type {
  PersistedBridgeState,
  PersistedDevice,
  PersistedPendingApproval,
  PersistedSession,
} from "./types.js";

const STATE_VERSION = 1 as const;

export class FileStore {
  private state: PersistedBridgeState;

  constructor(private readonly filePath: string) {
    this.state = this.loadState();
  }

  getPairCode(): string | null {
    return this.state.pairCode;
  }

  setPairCode(pairCode: string): void {
    this.state.pairCode = pairCode;
    this.persist();
  }

  getHookSecret(): string | null {
    return this.state.hookSecret;
  }

  setHookSecret(hookSecret: string): void {
    this.state.hookSecret = hookSecret;
    this.persist();
  }

  getJwtSecret(): string | null {
    return this.state.jwtSecret;
  }

  setJwtSecret(jwtSecret: string): void {
    this.state.jwtSecret = jwtSecret;
    this.persist();
  }

  getControlMode(): "monitor" | "remote" {
    return this.state.controlMode;
  }

  setControlMode(mode: "monitor" | "remote"): void {
    this.state.controlMode = mode;
    this.persist();
  }

  listDevices(): PersistedDevice[] {
    return this.state.devices.map((device) => ({ ...device }));
  }

  getDevice(deviceId: string): PersistedDevice | undefined {
    const device = this.state.devices.find((entry) => entry.id === deviceId);
    return device ? { ...device } : undefined;
  }

  upsertDevice(device: PersistedDevice): void {
    const index = this.state.devices.findIndex((entry) => entry.id === device.id);
    if (index >= 0) {
      this.state.devices[index] = { ...device };
    } else {
      this.state.devices.push({ ...device });
    }
    this.persist();
  }

  listDeviceTokens(): string[] {
    return Object.values(this.state.deviceTokens);
  }

  setDeviceToken(deviceId: string, token: string): void {
    this.state.deviceTokens[deviceId] = token;
    this.persist();
  }

  listSessions(): PersistedSession[] {
    return this.state.sessions.map((session) => ({
      ...session,
      outputBuffer: session.outputBuffer.map((event) => ({ ...event })),
    }));
  }

  upsertSession(session: PersistedSession): void {
    const normalized: PersistedSession = {
      ...session,
      outputBuffer: session.outputBuffer.map((event) => ({ ...event })),
    };
    const index = this.state.sessions.findIndex((entry) => entry.id === session.id);
    if (index >= 0) {
      this.state.sessions[index] = normalized;
    } else {
      this.state.sessions.push(normalized);
    }
    this.persist();
  }

  removeSession(sessionId: string): void {
    this.state.sessions = this.state.sessions.filter((s) => s.id !== sessionId);
    this.persist();
  }

  listPendingApprovals(): PersistedPendingApproval[] {
    return this.state.pendingApprovals.map((approval) => ({
      ...approval,
    }));
  }

  upsertPendingApproval(approval: PersistedPendingApproval): void {
    const normalized: PersistedPendingApproval = {
      ...approval,
    };
    const index = this.state.pendingApprovals.findIndex(
      (entry) => entry.id === approval.id
    );
    if (index >= 0) {
      this.state.pendingApprovals[index] = normalized;
    } else {
      this.state.pendingApprovals.push(normalized);
    }
    this.persist();
  }

  removePendingApproval(approvalId: string): void {
    const nextApprovals = this.state.pendingApprovals.filter(
      (entry) => entry.id !== approvalId
    );
    if (nextApprovals.length === this.state.pendingApprovals.length) {
      return;
    }
    this.state.pendingApprovals = nextApprovals;
    this.persist();
  }

  // --- Auto Approve Rules ---

  listAutoApproveRules(): PersistedBridgeState["autoApproveRules"] {
    return (this.state.autoApproveRules ?? []).map((r) => ({ ...r }));
  }

  addAutoApproveRule(rule: PersistedBridgeState["autoApproveRules"][number]): void {
    if (!this.state.autoApproveRules) {
      this.state.autoApproveRules = [];
    }
    this.state.autoApproveRules.push({ ...rule });
    this.persist();
  }

  removeAutoApproveRule(ruleId: string): boolean {
    if (!this.state.autoApproveRules) return false;
    const before = this.state.autoApproveRules.length;
    this.state.autoApproveRules = this.state.autoApproveRules.filter((r) => r.id !== ruleId);
    if (this.state.autoApproveRules.length < before) {
      this.persist();
      return true;
    }
    return false;
  }

  close(): void {
    // Synchronous file persistence does not keep open handles.
  }

  private loadState(): PersistedBridgeState {
    if (!existsSync(this.filePath)) {
      return this.createEmptyState();
    }

    try {
      const parsed = JSON.parse(readFileSync(this.filePath, "utf-8")) as PersistedBridgeState;
      if (parsed.version !== STATE_VERSION) {
        return this.createEmptyState();
      }
      return {
        version: STATE_VERSION,
        pairCode: parsed.pairCode ?? null,
        hookSecret: parsed.hookSecret ?? null,
        jwtSecret: parsed.jwtSecret ?? null,
        controlMode: parsed.controlMode ?? "monitor",
        devices: Array.isArray(parsed.devices) ? parsed.devices.map((device) => ({ ...device })) : [],
        deviceTokens: parsed.deviceTokens ?? {},
        sessions: Array.isArray(parsed.sessions)
          ? parsed.sessions.map((session) => ({
              ...session,
              outputBuffer: Array.isArray(session.outputBuffer)
                ? session.outputBuffer.map((event) => ({ ...event }))
                : [],
            }))
          : [],
        pendingApprovals: Array.isArray(parsed.pendingApprovals)
          ? parsed.pendingApprovals.map((approval) => ({
              ...approval,
            }))
          : [],
        autoApproveRules: Array.isArray(parsed.autoApproveRules)
          ? parsed.autoApproveRules.map((r) => ({ ...r }))
          : [],
      };
    } catch {
      return this.createEmptyState();
    }
  }

  private createEmptyState(): PersistedBridgeState {
    return {
      version: STATE_VERSION,
      pairCode: null,
      hookSecret: null,
      jwtSecret: null,
      controlMode: "monitor",
      devices: [],
      deviceTokens: {},
      sessions: [],
      pendingApprovals: [],
      autoApproveRules: [],
    };
  }

  private persist(): void {
    mkdirSync(dirname(this.filePath), { recursive: true });
    const tmpPath = `${this.filePath}.tmp`;
    writeFileSync(tmpPath, JSON.stringify(this.state, null, 2) + "\n", "utf-8");
    renameSync(tmpPath, this.filePath);
  }
}
