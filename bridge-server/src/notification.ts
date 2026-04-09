import type { SessionStore } from "./session-store.js";

/**
 * Push notification service.
 *
 * Supports Firebase Cloud Messaging (FCM) for sending push notifications
 * to the Android app when it's backgrounded.
 *
 * FCM setup is optional — the system works without it (WebSocket-only).
 * To enable, provide a Firebase service account JSON path via config.
 */
export class NotificationService {
  private fcmEnabled = false;
  private messaging: FirebaseMessaging | null = null;
  private fcmStatus: "disabled" | "enabled" | "failed" = "disabled";
  private lastInitError: string | null = null;

  constructor(private sessionStore: SessionStore) {}

  /**
   * Initialize FCM. Call this only if you want push notifications.
   */
  async initFCM(serviceAccountPath: string): Promise<void> {
    try {
      // Dynamic import to keep FCM optional
      const admin = await import("firebase-admin");
      const { readFileSync } = await import("node:fs");
      const serviceAccount = JSON.parse(
        readFileSync(serviceAccountPath, "utf-8")
      );
      admin.default.initializeApp({
        credential: admin.default.credential.cert(serviceAccount),
      });
      this.messaging = admin.default.messaging();
      this.fcmEnabled = true;
      this.fcmStatus = "enabled";
      this.lastInitError = null;
      console.log("[FCM] Firebase Cloud Messaging initialized");
    } catch (err) {
      console.warn("[FCM] Failed to initialize:", err);
      this.fcmEnabled = false;
      this.fcmStatus = "failed";
      this.lastInitError = err instanceof Error ? err.message : String(err);
    }
  }

  /**
   * Register a device's FCM token (called from Android app via WebSocket).
   */
  registerDevice(deviceId: string, fcmToken: string): void {
    this.sessionStore.setDeviceToken(deviceId, fcmToken);
  }

  getStatusSummary(): string {
    switch (this.fcmStatus) {
      case "enabled": {
        const tokenCount = this.sessionStore.getDeviceTokens().length;
        return `enabled (${tokenCount} token${tokenCount === 1 ? "" : "s"})`;
      }
      case "failed":
        return this.lastInitError
          ? `failed (${this.lastInitError})`
          : "failed";
      default:
        return "disabled (no push)";
    }
  }

  /**
   * Send a push notification for a permission request.
   */
  async sendPermissionNotification(
    approvalId: string,
    sessionId: string,
    toolName: string,
    description: string
  ): Promise<void> {
    if (!this.fcmEnabled || !this.messaging) return;

    const tokens = this.sessionStore.getDeviceTokens();
    if (tokens.length === 0) return;

    const message = {
      notification: {
        title: `Claude Code: ${toolName}`,
        body: description,
      },
      data: {
        type: "permission_request",
        approvalId,
        sessionId,
        toolName,
        description,
      },
      tokens,
    };

    try {
      await this.messaging.sendEachForMulticast(message);
    } catch (err) {
      console.warn("[FCM] Send failed:", err);
    }
  }

  /**
   * Send a generic notification.
   */
  async sendNotification(
    title: string,
    body: string,
    data?: Record<string, string>
  ): Promise<void> {
    if (!this.fcmEnabled || !this.messaging) return;

    const tokens = this.sessionStore.getDeviceTokens();
    if (tokens.length === 0) return;

    try {
      await this.messaging.sendEachForMulticast({
        notification: { title, body },
        data: data ?? {},
        tokens,
      });
    } catch (err) {
      console.warn("[FCM] Send failed:", err);
    }
  }
}

// Minimal type to avoid requiring firebase-admin types at compile time
interface FirebaseMessaging {
  sendEachForMulticast(message: unknown): Promise<unknown>;
}
