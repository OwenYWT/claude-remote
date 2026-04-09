import type { AutoApproveRule, OutputEvent, SessionStatus } from "../types.js";

export interface PersistedDevice {
  id: string;
  name: string;
  pairedAt: number;
  lastSeenAt: number;
}

export interface PersistedSession {
  id: string;
  cwd: string;
  status: SessionStatus;
  createdAt: number;
  updatedAt: number;
  outputBuffer: OutputEvent[];
}

export interface PersistedPendingApproval {
  id: string;
  sessionId: string;
  tool: string;
  input: unknown;
  description: string;
  timestamp: number;
}

export interface PersistedBridgeState {
  version: 1;
  pairCode: string | null;
  hookSecret: string | null;
  jwtSecret: string | null;
  controlMode: "monitor" | "remote";
  devices: PersistedDevice[];
  deviceTokens: Record<string, string>;
  sessions: PersistedSession[];
  pendingApprovals: PersistedPendingApproval[];
  autoApproveRules: AutoApproveRule[];
}
