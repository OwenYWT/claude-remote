import { homedir } from "node:os";
import { join } from "node:path";

export interface BridgeRuntimeConfig {
  port: number;
  host: string;
  jwtSecret: string;
  hookSecret: string | null;
  fcmServiceAccount: string | null;
  stateFilePath: string;
  outputBufferSize: number;
  approvalTimeoutMs: number;
}

function parseIntOrDefault(value: string | undefined, fallback: number): number {
  const parsed = Number.parseInt(value ?? "", 10);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): BridgeRuntimeConfig {
  return {
    port: parseIntOrDefault(env.BRIDGE_PORT, 3100),
    host: env.BRIDGE_HOST ?? "0.0.0.0",
    jwtSecret: env.BRIDGE_JWT_SECRET ?? "random",
    hookSecret: env.BRIDGE_HOOK_SECRET ?? null,
    fcmServiceAccount: env.BRIDGE_FCM_SERVICE_ACCOUNT ?? null,
    stateFilePath:
      env.BRIDGE_STATE_FILE ??
      join(homedir(), ".claude-remote", "bridge-state.json"),
    outputBufferSize: parseIntOrDefault(env.BRIDGE_OUTPUT_BUFFER_SIZE, 500),
    approvalTimeoutMs: parseIntOrDefault(
      env.BRIDGE_APPROVAL_TIMEOUT_MS,
      5 * 60 * 1000
    ),
  };
}
