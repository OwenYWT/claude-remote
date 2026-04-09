import jwt from "jsonwebtoken";
import { randomInt, randomUUID } from "node:crypto";
import type { FileStore } from "./persistence/file-store.js";
import type { PersistedDevice } from "./persistence/types.js";

const TOKEN_EXPIRY = "365d"; // long-lived — revoke by changing JWT secret

export interface AuthPayload {
  deviceId: string;
  deviceName: string;
  pairedAt: number;
}

export class AuthManager {
  constructor(
    private readonly jwtSecret: string,
    private readonly store: FileStore
  ) {
    if (!this.store.getPairCode()) {
      this.store.setPairCode(this.generatePairCode());
    }
  }

  getPairCode(): string {
    const pairCode = this.store.getPairCode();
    if (!pairCode) {
      const generated = this.generatePairCode();
      this.store.setPairCode(generated);
      return generated;
    }
    return pairCode;
  }

  isPaired(): boolean {
    return this.store.listDevices().length > 0;
  }

  /**
   * Attempt to pair with the given code.
   * Returns a JWT token on success, null on failure.
   */
  pair(code: string, deviceName: string): string | null {
    if (code !== this.getPairCode()) {
      return null;
    }
    const now = Date.now();
    const device: PersistedDevice = {
      id: randomUUID(),
      name: deviceName,
      pairedAt: now,
      lastSeenAt: now,
    };
    this.store.upsertDevice(device);
    this.store.setPairCode(this.generatePairCode());

    const payload: AuthPayload = {
      deviceId: device.id,
      deviceName: device.name,
      pairedAt: device.pairedAt,
    };

    return jwt.sign(payload, this.jwtSecret, { expiresIn: TOKEN_EXPIRY });
  }

  /**
   * Verify a JWT token. Returns the decoded payload or null.
   */
  verify(token: string): AuthPayload | null {
    try {
      const payload = jwt.verify(token, this.jwtSecret) as AuthPayload;
      const device = this.store.getDevice(payload.deviceId);
      if (!device) {
        return null;
      }
      this.store.upsertDevice({
        ...device,
        name: payload.deviceName || device.name,
        lastSeenAt: Date.now(),
      });
      return payload;
    } catch {
      return null;
    }
  }

  /**
   * Generate a new pair code (for re-pairing or multi-device).
   */
  regeneratePairCode(): string {
    const pairCode = this.generatePairCode();
    this.store.setPairCode(pairCode);
    return pairCode;
  }

  private generatePairCode(): string {
    return String(randomInt(100000, 999999));
  }
}
