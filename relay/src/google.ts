// Firebase ID token verification and FCM HTTP v1 delivery.
import { createRemoteJWKSet, importPKCS8, jwtVerify, SignJWT } from "jose";
import type { SendResult } from "./app.ts";

const firebaseKeys = createRemoteJWKSet(
  new URL("https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com"),
);

export async function verifyFirebaseToken(idToken: string, projectId: string): Promise<string | null> {
  try {
    const { payload } = await jwtVerify(idToken, firebaseKeys, {
      issuer: `https://securetoken.google.com/${projectId}`,
      audience: projectId,
      algorithms: ["RS256"],
    });
    const now = Math.floor(Date.now() / 1000);
    if (typeof payload.sub !== "string" || !payload.sub || payload.sub.length > 128) return null;
    if (typeof payload.auth_time === "number" && payload.auth_time > now + 300) return null;
    return payload.sub;
  } catch {
    return null;
  }
}

interface ServiceAccount {
  client_email: string;
  private_key: string;
  project_id: string;
}

export class FcmSender {
  private account: ServiceAccount;
  private cached: { token: string; expiresAt: number } | null = null;

  constructor(serviceAccountJson: string) {
    const account = JSON.parse(serviceAccountJson) as ServiceAccount;
    if (!account.client_email || !account.private_key || !account.project_id)
      throw new Error("FCM service account is incomplete");
    this.account = account;
  }

  private async accessToken(): Promise<string> {
    const now = Math.floor(Date.now() / 1000);
    if (this.cached && this.cached.expiresAt - 60 > now) return this.cached.token;
    const key = await importPKCS8(this.account.private_key, "RS256");
    const assertion = await new SignJWT({ scope: "https://www.googleapis.com/auth/firebase.messaging" })
      .setProtectedHeader({ alg: "RS256", typ: "JWT" })
      .setIssuer(this.account.client_email)
      .setAudience("https://oauth2.googleapis.com/token")
      .setIssuedAt(now)
      .setExpirationTime(now + 3600)
      .sign(key);
    const response = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
    });
    if (!response.ok) throw new Error(`OAuth token request failed: ${response.status}`);
    const body = (await response.json()) as { access_token: string; expires_in: number };
    this.cached = { token: body.access_token, expiresAt: now + body.expires_in };
    return body.access_token;
  }

  async send(token: string, data: Record<string, string>): Promise<SendResult> {
    const response = await fetch(
      `https://fcm.googleapis.com/v1/projects/${this.account.project_id}/messages:send`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${await this.accessToken()}`, "Content-Type": "application/json" },
        // Data-only and high priority: the app's service runs even in the background and shows it.
        body: JSON.stringify({ message: { token, data, android: { priority: "HIGH", ttl: "86400s" } } }),
      },
    );
    if (response.ok) return "sent";
    const error = (await response.json().catch(() => null)) as {
      error?: { status?: string; details?: { errorCode?: string }[] };
    } | null;
    const code = error?.error?.details?.find((d) => d.errorCode)?.errorCode;
    if (response.status === 404 || code === "UNREGISTERED") return "unregistered";
    return "failed";
  }
}
