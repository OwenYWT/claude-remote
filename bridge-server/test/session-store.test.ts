import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { FileStore } from "../src/persistence/file-store.js";
import { SessionStore } from "../src/session-store.js";

function createTempFilePath(): string {
  const dir = mkdtempSync(join(tmpdir(), "claude-remote-session-store-"));
  return join(dir, "bridge-state.json");
}

test("session store restores persisted approvals as stale after restart", () => {
  const filePath = createTempFilePath();
  const firstStore = new FileStore(filePath);
  const firstSessionStore = new SessionStore(firstStore);

  firstSessionStore.addApproval({
    id: "approval-1",
    sessionId: "session-1",
    tool: "Bash",
    input: { command: "pwd" },
    description: "Run command: pwd",
    timestamp: 1,
    recoverable: true,
    resolve: () => undefined,
  });

  firstStore.close();

  const reopenedStore = new FileStore(filePath);
  const reopenedSessionStore = new SessionStore(reopenedStore);
  const approval = reopenedSessionStore.getApproval("approval-1");

  assert.ok(approval);
  assert.equal(approval?.recoverable, false);
  assert.equal(reopenedSessionStore.dismissApproval("approval-1"), true);
  assert.equal(reopenedSessionStore.getApproval("approval-1"), undefined);
  assert.deepEqual(reopenedStore.listPendingApprovals(), []);
  reopenedStore.close();
});
