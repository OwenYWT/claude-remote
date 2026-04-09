import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { FileStore } from "../src/persistence/file-store.js";

function createTempFilePath(): string {
  const dir = mkdtempSync(join(tmpdir(), "claude-remote-"));
  return join(dir, "bridge-state.json");
}

test("file store persists devices and sessions across reopen", () => {
  const filePath = createTempFilePath();

  {
    const store = new FileStore(filePath);
    store.setPairCode("123456");
    store.setHookSecret("hook-secret");
    store.upsertDevice({
      id: "device-1",
      name: "Pixel",
      pairedAt: 1,
      lastSeenAt: 1,
    });
    store.setDeviceToken("device-1", "token-1");
    store.upsertSession({
      id: "session-1",
      cwd: "/tmp/project",
      status: "idle",
      createdAt: 1,
      updatedAt: 1,
      outputBuffer: [
        {
          type: "system",
          content: "hello",
          timestamp: 1,
        },
      ],
    });
    store.upsertPendingApproval({
      id: "approval-1",
      sessionId: "session-1",
      tool: "Bash",
      input: { command: "pwd" },
      description: "Run command: pwd",
      timestamp: 2,
    });
    store.close();
  }

  const reopened = new FileStore(filePath);
  assert.equal(reopened.getPairCode(), "123456");
  assert.equal(reopened.getHookSecret(), "hook-secret");
  assert.deepEqual(reopened.listDeviceTokens(), ["token-1"]);
  assert.equal(reopened.listDevices()[0]?.name, "Pixel");
  assert.equal(reopened.listSessions()[0]?.outputBuffer[0]?.content, "hello");
  assert.equal(reopened.listPendingApprovals()[0]?.description, "Run command: pwd");
  reopened.close();
});
