import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import express from "express";
import { createServer } from "node:http";
import { createHookRouter } from "../src/hook-handler.js";
import { FileStore } from "../src/persistence/file-store.js";
import { SessionStore } from "../src/session-store.js";

function createTempFilePath(): string {
  const dir = mkdtempSync(join(tmpdir(), "claude-remote-hooks-"));
  return join(dir, "bridge-state.json");
}

async function startHookServer(secret: string | null) {
  const app = express();
  app.use(express.json());

  const sessionStore = new SessionStore(new FileStore(createTempFilePath()));
  const router = createHookRouter(
    sessionStore,
    {
      setSessionStatus: () => undefined,
    } as never,
    {
      broadcastPermissionRequest: () => undefined,
      broadcast: () => undefined,
    } as never,
    {
      sendPermissionNotification: async () => undefined,
    } as never,
    {
      approvalTimeoutMs: 100,
      hookSecret: secret,
    }
  );

  app.use("/hooks", router);
  const server = createServer(app);

  await new Promise<void>((resolve) => {
    server.listen(0, "127.0.0.1", () => resolve());
  });

  const address = server.address();
  if (!address || typeof address === "string") {
    throw new Error("Failed to bind test server");
  }

  return {
    sessionStore,
    baseUrl: `http://127.0.0.1:${address.port}`,
    close: async () =>
      await new Promise<void>((resolve, reject) => {
        server.close((err) => {
          if (err) {
            reject(err);
            return;
          }
          resolve();
        });
      }),
  };
}

test("hook router rejects requests with an invalid secret", async () => {
  const server = await startHookServer("bridge-secret");

  try {
    const response = await fetch(`${server.baseUrl}/hooks/pre-tool-use`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
      },
      body: JSON.stringify({
        session_id: "session-1",
        tool_name: "Read",
        tool_input: { file_path: "/tmp/demo.txt" },
      }),
    });

    assert.equal(response.status, 401);
    const payload = (await response.json()) as {
      decision?: string;
      reason?: string;
    };
    assert.equal(payload.decision, "deny");
    assert.equal(payload.reason, "unauthorized");
  } finally {
    await server.close();
  }
});

test("hook router auto-allows safe tools when the secret matches", async () => {
  const server = await startHookServer("bridge-secret");

  try {
    const response = await fetch(
      `${server.baseUrl}/hooks/pre-tool-use?secret=bridge-secret`,
      {
        method: "POST",
        headers: {
          "content-type": "application/json",
        },
        body: JSON.stringify({
          session_id: "session-1",
          tool_name: "Read",
          tool_input: { file_path: "/tmp/demo.txt" },
        }),
      }
    );

    assert.equal(response.status, 200);
    const payload = (await response.json()) as { decision?: string };
    assert.equal(payload.decision, "allow");
  } finally {
    await server.close();
  }
});
