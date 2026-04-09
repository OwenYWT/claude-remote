# Claude Remote Daily-Usable Implementation Plan

> **For agentic workers:** REQUIRED: Use superpowers:subagent-driven-development (if subagents available) or superpowers:executing-plans to implement this plan. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make Claude Remote stable enough for daily single-user use on one Mac plus one Android phone, including prompt sending, live output, permission approvals, reconnect recovery, and basic persistence.

**Architecture:** Keep the current local-first architecture: Claude Code runs on the Mac, a TypeScript bridge server brokers WebSocket and hook traffic, and the Android app is the only remote client. Add local file-backed persistence on the bridge, explicit connection recovery in the Android state machine, and a push-notification path for permission approvals without introducing accounts, cloud relay, or multi-user abstractions.

**Tech Stack:** TypeScript, Node.js, Express, ws, jsonwebtoken, JSON file persistence on the bridge, Kotlin, Jetpack Compose, OkHttp WebSocket, Kotlin coroutines, Firebase Cloud Messaging.

---

## File Structure

### Bridge Server
- Modify: `bridge-server/package.json`
  - Add persistence and test dependencies plus test scripts.
- Create: `bridge-server/src/persistence/file-store.ts`
  - Own local file bootstrap and CRUD for devices, sessions, approvals, and device tokens.
- Create: `bridge-server/src/persistence/types.ts`
  - Shared persisted-record types to keep storage concerns isolated.
- Modify: `bridge-server/src/auth.ts`
  - Replace the current single-boolean pairing model with persistent device records.
- Modify: `bridge-server/src/session-store.ts`
  - Move pending approvals and device-token access behind a persistence-aware store.
- Modify: `bridge-server/src/claude-manager.ts`
  - Persist session metadata and recent output snapshots needed for reconnect and recovery.
- Modify: `bridge-server/src/ws-handler.ts`
  - Add reconnect hydration flows and explicit device-token registration handling.
- Modify: `bridge-server/src/hook-handler.ts`
  - Add local-secret protection and persistence-aware approval lifecycle.
- Modify: `bridge-server/src/notification.ts`
  - Send push notifications through registered device tokens.
- Modify: `bridge-server/src/index.ts`
  - Wire persistent store, config, and startup recovery together.
- Modify: `bridge-server/src/types.ts`
  - Extend protocol types for hydration, token registration, and recovery.
- Create: `bridge-server/src/config.ts`
  - Centralize bridge runtime configuration instead of scattering env reads.
- Create: `bridge-server/test/auth.test.ts`
  - Verify pairing persistence and token validation behavior.
- Create: `bridge-server/test/session-store.test.ts`
  - Verify approval persistence, cleanup, and token registration.
- Create: `bridge-server/test/ws-handler.test.ts`
  - Verify hydration and reconnect flows at protocol level.
- Create: `bridge-server/test/hook-handler.test.ts`
  - Verify hook secret enforcement and approval timeout behavior.

### Android App
- Modify: `android-app/app/build.gradle.kts`
  - Add Firebase Messaging and any test/runtime dependencies needed for state recovery.
- Modify: `android-app/app/src/main/AndroidManifest.xml`
  - Register messaging service and notification metadata.
- Create: `android-app/app/src/main/java/com/clauderemote/data/SessionRecoveryStore.kt`
  - Persist current server URL, selected session, and reconnect context.
- Modify: `android-app/app/src/main/java/com/clauderemote/data/TokenStore.kt`
  - Store device id and notification token metadata.
- Modify: `android-app/app/src/main/java/com/clauderemote/data/WebSocketClient.kt`
  - Add reconnect resubscribe, device-token registration, and bounded outbound replay.
- Modify: `android-app/app/src/main/java/com/clauderemote/viewmodel/AppViewModel.kt`
  - Split pairing from long-lived connection state and make session recovery deterministic.
- Modify: `android-app/app/src/main/java/com/clauderemote/model/Models.kt`
  - Extend protocol models for hydration, reconnect state, and device-token registration.
- Modify: `android-app/app/src/main/java/com/clauderemote/MainActivity.kt`
  - Restore last session and handle notification deep links.
- Create: `android-app/app/src/main/java/com/clauderemote/notification/ClaudeRemoteMessagingService.kt`
  - Receive FCM tokens and incoming approval notifications.
- Create: `android-app/app/src/main/java/com/clauderemote/notification/NotificationRouter.kt`
  - Build notifications and deep-link payload routing.
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/PairScreen.kt`
  - Improve validation and setup feedback.
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/DashboardScreen.kt`
  - Show reconnect state, pending approvals, and creation with initial prompt.
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/SessionScreen.kt`
  - Show clearer session state, recovery state, and approval UX.
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/SettingsScreen.kt`
  - Expose push status, reconnect diagnostics, and device identity.

### Docs
- Create: `README.md`
  - Document local-first architecture, setup, pairing, hook installation, and day-to-day usage.
- Create: `docs/architecture.md`
  - Capture the runtime model and recovery guarantees.

### Task 1: Add Bridge Configuration and Persistent Storage

**Files:**
- Create: `bridge-server/src/config.ts`
- Create: `bridge-server/src/persistence/types.ts`
- Create: `bridge-server/src/persistence/sqlite-store.ts`
- Modify: `bridge-server/src/index.ts`
- Modify: `bridge-server/package.json`
- Test: `bridge-server/test/file-store.test.ts`

- [ ] **Step 1: Write the failing persistence test**

```ts
import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { SqliteStore } from "../src/persistence/sqlite-store.js";

test("sqlite store persists devices and sessions across reopen", () => {
  const dir = mkdtempSync(join(tmpdir(), "claude-remote-"));
  const dbPath = join(dir, "bridge.db");

  {
    const store = new SqliteStore(dbPath);
    store.upsertDevice({ id: "device-1", name: "Pixel", pairedAt: 1 });
    store.upsertSession({
      id: "session-1",
      cwd: "/tmp/project",
      status: "idle",
      createdAt: 1,
      updatedAt: 1,
    });
    store.close();
  }

  const reopened = new SqliteStore(dbPath);
  assert.equal(reopened.listDevices().length, 1);
  assert.equal(reopened.listSessions().length, 1);
  reopened.close();
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd bridge-server && node --test test/file-store.test.ts`
Expected: FAIL because `file-store.ts` does not exist yet.

- [ ] **Step 3: Write minimal implementation**

```ts
export class FileStore {
  constructor(private readonly filePath: string) {}
  upsertDevice(device: PersistedDevice): void {}
  listDevices(): PersistedDevice[] { return []; }
  upsertSession(session: PersistedSession): void {}
  listSessions(): PersistedSession[] { return []; }
  close(): void {}
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `cd bridge-server && npm test -- file-store`
Expected: PASS for the persistence reopen test.

- [ ] **Step 5: Commit**

```bash
git add bridge-server/package.json bridge-server/src/config.ts bridge-server/src/persistence bridge-server/test/file-store.test.ts
git commit -m "feat: add persistent bridge storage"
```

### Task 2: Persist Pairing and Session Metadata

**Files:**
- Modify: `bridge-server/src/auth.ts`
- Modify: `bridge-server/src/session-store.ts`
- Modify: `bridge-server/src/claude-manager.ts`
- Modify: `bridge-server/src/index.ts`
- Modify: `bridge-server/src/types.ts`
- Test: `bridge-server/test/auth.test.ts`
- Test: `bridge-server/test/session-store.test.ts`

- [ ] **Step 1: Write the failing auth persistence test**

```ts
test("paired devices survive bridge restart", () => {
  const auth = createAuthManagerBackedByTempDb();
  const token = auth.pair("123456", "Pixel 9");

  const reopened = createAuthManagerBackedBySameTempDb();
  const payload = reopened.verify(token);
  assert.equal(payload.deviceName, "Pixel 9");
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd bridge-server && npm test -- auth`
Expected: FAIL because current auth state is memory-only.

- [ ] **Step 3: Write minimal implementation**

```ts
export interface PairedDeviceRecord {
  id: string;
  name: string;
  pairedAt: number;
  lastSeenAt: number;
}

pair(code: string, deviceName: string): string {
  const device = this.deviceStore.createDevice(deviceName);
  return jwt.sign(device, this.jwtSecret, { expiresIn: TOKEN_EXPIRY });
}
```

- [ ] **Step 4: Run targeted tests**

Run: `cd bridge-server && npm test -- auth session-store`
Expected: PASS for pairing persistence and approval lifecycle tests.

- [ ] **Step 5: Commit**

```bash
git add bridge-server/src/auth.ts bridge-server/src/session-store.ts bridge-server/src/claude-manager.ts bridge-server/src/index.ts bridge-server/src/types.ts bridge-server/test/auth.test.ts bridge-server/test/session-store.test.ts
git commit -m "feat: persist pairing and session metadata"
```

### Task 3: Add Reconnect Hydration to the Bridge Protocol

**Files:**
- Modify: `bridge-server/src/ws-handler.ts`
- Modify: `bridge-server/src/types.ts`
- Modify: `bridge-server/src/session-store.ts`
- Test: `bridge-server/test/ws-handler.test.ts`

- [ ] **Step 1: Write the failing hydration test**

```ts
test("authenticated client receives session hydration after reconnect", async () => {
  const { server, connectAuthenticatedClient } = await createHarness();
  await seedSession(server.store, { id: "session-1", cwd: "/tmp/project" });

  const client = await connectAuthenticatedClient();
  const hydration = await client.nextMessage("hydration");

  assert.equal(hydration.sessions[0].id, "session-1");
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd bridge-server && npm test -- ws-handler`
Expected: FAIL because the current protocol only emits `auth_ok` and requires manual pulls.

- [ ] **Step 3: Write minimal implementation**

```ts
this.send(clientId, {
  type: "hydration",
  sessions: this.claudeManager.listSessions(),
  pendingApprovals: this.sessionStore.listPendingApprovalsForDevice(deviceId),
  selectedSessionId: null,
});
```

- [ ] **Step 4: Run targeted tests**

Run: `cd bridge-server && npm test -- ws-handler`
Expected: PASS for reconnect hydration and subscription restoration tests.

- [ ] **Step 5: Commit**

```bash
git add bridge-server/src/ws-handler.ts bridge-server/src/types.ts bridge-server/src/session-store.ts bridge-server/test/ws-handler.test.ts
git commit -m "feat: add websocket hydration flow"
```

### Task 4: Secure Hooks and Register Device Tokens

**Files:**
- Modify: `bridge-server/src/hook-handler.ts`
- Modify: `bridge-server/src/notification.ts`
- Modify: `bridge-server/src/types.ts`
- Modify: `bridge-server/src/ws-handler.ts`
- Test: `bridge-server/test/hook-handler.test.ts`

- [ ] **Step 1: Write the failing hook security test**

```ts
test("pre-tool-use rejects requests without bridge hook secret", async () => {
  const response = await request(app)
    .post("/hooks/pre-tool-use")
    .send({ tool_name: "Bash", session_id: "session-1" });

  assert.equal(response.statusCode, 401);
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd bridge-server && npm test -- hook-handler`
Expected: FAIL because hooks currently have no auth check.

- [ ] **Step 3: Write minimal implementation**

```ts
const secret = req.header("x-bridge-hook-secret");
if (config.hookSecret && secret !== config.hookSecret) {
  return res.status(401).json({ decision: "deny", reason: "unauthorized" });
}
```

- [ ] **Step 4: Run targeted tests**

Run: `cd bridge-server && npm test -- hook-handler`
Expected: PASS for hook secret and approval timeout coverage.

- [ ] **Step 5: Commit**

```bash
git add bridge-server/src/hook-handler.ts bridge-server/src/notification.ts bridge-server/src/types.ts bridge-server/src/ws-handler.ts bridge-server/test/hook-handler.test.ts
git commit -m "feat: secure hooks and register notification tokens"
```

### Task 5: Refactor Android Connection State for Deterministic Recovery

**Files:**
- Create: `android-app/app/src/main/java/com/clauderemote/data/SessionRecoveryStore.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/data/TokenStore.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/data/WebSocketClient.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/viewmodel/AppViewModel.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/model/Models.kt`

- [ ] **Step 1: Write the failing recovery test or harness assertion**

```kotlin
@Test
fun reconnectRestoresSelectedSession() = runTest {
    val store = FakeSessionRecoveryStore(selectedSessionId = "session-1")
    val vm = AppViewModel(..., recoveryStore = store)

    vm.onAuthenticated(hydrationWithSession("session-1"))

    assertEquals("session-1", vm.uiState.value.currentSessionId)
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd android-app && ./gradlew testDebugUnitTest`
Expected: FAIL because session recovery storage and hydration handling do not exist.

- [ ] **Step 3: Write minimal implementation**

```kotlin
data class RecoverySnapshot(
    val serverUrl: String,
    val selectedSessionId: String?,
)

class SessionRecoveryStore(...) {
    fun save(snapshot: RecoverySnapshot) { ... }
    fun load(): RecoverySnapshot? = ...
}
```

- [ ] **Step 4: Run targeted tests**

Run: `cd android-app && ./gradlew testDebugUnitTest`
Expected: PASS for pairing, reconnect, and selected-session recovery tests.

- [ ] **Step 5: Commit**

```bash
git add android-app/app/src/main/java/com/clauderemote/data android-app/app/src/main/java/com/clauderemote/viewmodel/AppViewModel.kt android-app/app/src/main/java/com/clauderemote/model/Models.kt
git commit -m "feat: stabilize android reconnect recovery"
```

### Task 6: Add Android Push Notification Wiring

**Files:**
- Modify: `android-app/app/build.gradle.kts`
- Modify: `android-app/app/src/main/AndroidManifest.xml`
- Create: `android-app/app/src/main/java/com/clauderemote/notification/ClaudeRemoteMessagingService.kt`
- Create: `android-app/app/src/main/java/com/clauderemote/notification/NotificationRouter.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/MainActivity.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/viewmodel/AppViewModel.kt`

- [ ] **Step 1: Add the failing notification token registration test or log assertion**

```kotlin
@Test
fun newFcmTokenIsForwardedToBridge() = runTest {
    val vm = AppViewModel(..., wsClient = fakeClient)
    vm.onNewPushToken("token-123")
    assertEquals("token-123", fakeClient.lastRegisteredPushToken)
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd android-app && ./gradlew testDebugUnitTest`
Expected: FAIL because there is no push-token path.

- [ ] **Step 3: Write minimal implementation**

```kotlin
class ClaudeRemoteMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        NotificationRouter.persistToken(applicationContext, token)
    }
}
```

- [ ] **Step 4: Run targeted tests**

Run: `cd android-app && ./gradlew testDebugUnitTest`
Expected: PASS for push-token forwarding and notification deep-link routing.

- [ ] **Step 5: Commit**

```bash
git add android-app/app/build.gradle.kts android-app/app/src/main/AndroidManifest.xml android-app/app/src/main/java/com/clauderemote/notification android-app/app/src/main/java/com/clauderemote/MainActivity.kt android-app/app/src/main/java/com/clauderemote/viewmodel/AppViewModel.kt
git commit -m "feat: wire android push approvals"
```

### Task 7: Polish the Daily-Use UI Flows

**Files:**
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/PairScreen.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/DashboardScreen.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/SessionScreen.kt`
- Modify: `android-app/app/src/main/java/com/clauderemote/ui/screen/SettingsScreen.kt`
- Create: `README.md`
- Create: `docs/architecture.md`

- [ ] **Step 1: Write the failing UI-state assertions**

```kotlin
@Test
fun dashboardShowsReconnectBannerWhenSocketIsRecovering() = runTest {
    val state = DashboardUiState(connectionState = ConnectionState.RECONNECTING)
    assertTrue(state.showReconnectBanner)
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd android-app && ./gradlew testDebugUnitTest`
Expected: FAIL because the UI state does not model reconnect banners yet.

- [ ] **Step 3: Write minimal implementation**

```kotlin
val showReconnectBanner = connectionState == ConnectionState.RECONNECTING
```

- [ ] **Step 4: Run validation**

Run: `cd android-app && ./gradlew assembleDebug`
Expected: BUILD SUCCESSFUL with updated screens and docs checked in.

- [ ] **Step 5: Commit**

```bash
git add android-app/app/src/main/java/com/clauderemote/ui/screen README.md docs/architecture.md
git commit -m "feat: polish claude remote daily-use flows"
```
