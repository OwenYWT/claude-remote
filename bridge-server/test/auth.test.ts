import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { AuthManager } from "../src/auth.js";
import { FileStore } from "../src/persistence/file-store.js";

function createTempFilePath(): string {
  const dir = mkdtempSync(join(tmpdir(), "claude-remote-auth-"));
  return join(dir, "bridge-state.json");
}

test("paired devices survive bridge restart", () => {
  const filePath = createTempFilePath();
  const firstStore = new FileStore(filePath);
  const firstAuth = new AuthManager("test-secret", firstStore);
  const pairCode = firstAuth.getPairCode();
  const token = firstAuth.pair(pairCode, "Pixel 9");

  assert.ok(token, "pair should return a token");
  assert.equal(firstAuth.isPaired(), true);

  const secondStore = new FileStore(filePath);
  const secondAuth = new AuthManager("test-secret", secondStore);
  const payload = secondAuth.verify(token!);

  assert.ok(payload, "token should verify after restart");
  assert.equal(payload?.deviceName, "Pixel 9");
  assert.equal(secondAuth.isPaired(), true);
});

test("verify rejects unknown persisted devices", () => {
  const filePath = createTempFilePath();
  const firstStore = new FileStore(filePath);
  const firstAuth = new AuthManager("test-secret", firstStore);
  const token = firstAuth.pair(firstAuth.getPairCode(), "Pixel 9");

  const secondStore = new FileStore(createTempFilePath());
  const secondAuth = new AuthManager("test-secret", secondStore);

  assert.equal(secondAuth.verify(token!), null);
});
