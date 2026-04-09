import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { ClaudeManager } from "../src/claude-manager.js";
import { FileStore } from "../src/persistence/file-store.js";

function createTempFilePath(): string {
  const dir = mkdtempSync(join(tmpdir(), "claude-remote-claude-"));
  return join(dir, "bridge-state.json");
}

test("claude manager restores sessions persisted in the state file", () => {
  const filePath = createTempFilePath();
  const store = new FileStore(filePath);
  store.upsertSession({
    id: "session-1",
    cwd: "/tmp/project",
    status: "running",
    createdAt: 1,
    updatedAt: 2,
    outputBuffer: [
      {
        type: "assistant",
        content: "persisted output",
        timestamp: 2,
      },
    ],
  });

  const manager = new ClaudeManager(new FileStore(filePath), 10);
  const session = manager.getSession("session-1");

  assert.ok(session, "restored session should exist");
  assert.equal(session?.status, "idle");
  assert.equal(manager.getOutputBuffer("session-1")[0]?.content, "persisted output");
});
