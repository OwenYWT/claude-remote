import express from "express";
import { createServer } from "node:http";
import { randomBytes } from "node:crypto";
import { networkInterfaces } from "node:os";
import { ClaudeManager } from "./claude-manager.js";
import { SessionStore } from "./session-store.js";
import { AuthManager } from "./auth.js";
import { WsHandler } from "./ws-handler.js";
import { NotificationService } from "./notification.js";
import { createHookRouter } from "./hook-handler.js";
import { loadConfig } from "./config.js";
import { FileStore } from "./persistence/file-store.js";
import qrcode from "qrcode-terminal";

async function main(): Promise<void> {
  const config = loadConfig();

  // --- Initialize modules ---
  const store = new FileStore(config.stateFilePath);
  const hookSecret =
    config.hookSecret ??
    store.getHookSecret() ??
    randomBytes(24).toString("hex");
  if (store.getHookSecret() !== hookSecret) {
    store.setHookSecret(hookSecret);
  }

  // Persist JWT secret so pairing survives server restarts
  const jwtSecret =
    config.jwtSecret !== "random"
      ? config.jwtSecret
      : store.getJwtSecret() ?? randomBytes(32).toString("hex");
  if (store.getJwtSecret() !== jwtSecret) {
    store.setJwtSecret(jwtSecret);
  }

  const authManager = new AuthManager(jwtSecret, store);
  const claudeManager = new ClaudeManager(store, config.outputBufferSize);
  const sessionStore = new SessionStore(store);
  const notificationService = new NotificationService(sessionStore);

  // Discover existing Claude Code sessions
  const discovered = claudeManager.discoverSessions();
  if (discovered > 0) {
    console.log(`[Startup] Discovered ${discovered} running Claude Code session(s)`);
  }

  // --- Express app ---
  const app = express();
  app.use(express.json({ limit: "1mb" }));

  // Health check
  app.get("/health", (_req, res) => {
    res.json({
      status: "ok",
      sessions: claudeManager.listSessions().length,
      paired: authManager.isPaired(),
    });
  });

  // QR code data endpoint
  app.get("/qr", (_req, res) => {
    const pairCode = authManager.getPairCode();
    const baseUrl = `http://${getLocalIp()}:${config.port}`;
    const qrData = `${baseUrl}#${pairCode}`;
    res.type("text/plain").send(qrData);
  });

  // --- HTTP + WebSocket server ---
  const server = createServer(app);

  // WebSocket handler
  const wsHandler = new WsHandler(
    server,
    authManager,
    claudeManager,
    sessionStore
  );

  // Hook endpoints (no auth — called by local Claude Code)
  const hookRouter = createHookRouter(
    sessionStore,
    claudeManager,
    wsHandler,
    notificationService,
    {
      approvalTimeoutMs: config.approvalTimeoutMs,
      hookSecret,
    }
  );
  app.use("/hooks", hookRouter);

  // Optional: Initialize FCM
  if (config.fcmServiceAccount) {
    await notificationService.initFCM(config.fcmServiceAccount);
  }

  // Periodically clean up expired approvals
  setInterval(() => {
    const removed = sessionStore.removeExpiredApprovals(config.approvalTimeoutMs);
    if (removed > 0) {
      console.log(`[Cleanup] Removed ${removed} expired approvals`);
    }
  }, 30_000);

  // Periodically discover new sessions + sync conversation content
  setInterval(() => {
    const discovered = claudeManager.discoverSessions();
    if (discovered > 0) {
      wsHandler.broadcast({
        type: "sessions",
        sessions: claudeManager.listSessions(),
      });
    }
    // Sync JSONL conversation files for external sessions
    claudeManager.syncAllJsonl();
  }, 3_000);

  // Start server
  server.listen(config.port, config.host, () => {
    const pairCode = authManager.getPairCode();
    console.log("");
    console.log("╔══════════════════════════════════════════════╗");
    console.log("║     Claude Code Remote Control — Bridge      ║");
    console.log("╠══════════════════════════════════════════════╣");
    console.log(`║  Server:     http://${config.host}:${config.port}`.padEnd(48) + "║");
    console.log(`║  WebSocket:  ws://${config.host}:${config.port}/ws`.padEnd(48) + "║");
    console.log("║                                              ║");
    console.log(`║  Pair Code:  ${pairCode}                          ║`);
    console.log("║                                              ║");
    console.log(
      `║  FCM:        ${notificationService.getStatusSummary()}`.padEnd(48) + "║"
    );
    console.log(`║  Hook Auth:  enabled`.padEnd(48) + "║");
    console.log("╚══════════════════════════════════════════════╝");
    console.log("");
    console.log("Enter the pair code in the Android app to connect.");
    console.log("Hook endpoints ready at /hooks/*");
    console.log(`State file: ${config.stateFilePath}`);
    console.log("");

    // Print QR code for easy phone pairing
    const localIp = getLocalIp();
    const localQrData = `http://${localIp}:${config.port}#${pairCode}`;
    console.log("Scan QR code with the Android app to connect:");
    console.log(`  ${localQrData}`);
    console.log("");
    qrcode.generate(localQrData, { small: true }, (code: string) => {
      console.log(code);
    });
  });

  // Graceful shutdown: flush dirty sessions before exit
  const shutdown = () => {
    console.log("\n[Shutdown] Flushing state to disk...");
    claudeManager.flushNow();
    process.exit(0);
  };
  process.on("SIGINT", shutdown);
  process.on("SIGTERM", shutdown);
}

main().catch((err) => {
  console.error("Failed to start bridge server:", err);
  process.exit(1);
});

function getLocalIp(): string {
  const nets = networkInterfaces();
  for (const name of Object.keys(nets)) {
    for (const net of nets[name] ?? []) {
      if (net.family === "IPv4" && !net.internal) {
        return net.address;
      }
    }
  }
  return "127.0.0.1";
}
