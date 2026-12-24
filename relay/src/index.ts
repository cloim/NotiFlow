import { handle, HttpError, type Device, type Store } from "./app.ts";
import { FcmSender, verifyFirebaseToken } from "./google.ts";

export interface Env {
  DB: D1Database;
  FIREBASE_PROJECT_ID: string;
  FCM_SERVICE_ACCOUNT: string;
}

class D1Store implements Store {
  private db: D1Database;
  constructor(db: D1Database) {
    this.db = db;
  }

  async listDevices(uid: string): Promise<Device[]> {
    const { results } = await this.db
      .prepare(
        "SELECT device_id AS id, name, token, app_version AS appVersion, updated_at AS updatedAt FROM devices WHERE uid = ? ORDER BY updated_at DESC",
      )
      .bind(uid)
      .all<Device>();
    return results;
  }

  async saveDevice(uid: string, device: Device): Promise<void> {
    await this.db.batch([
      this.db
        .prepare("DELETE FROM devices WHERE token = ? AND NOT (uid = ? AND device_id = ?)")
        .bind(device.token, uid, device.id),
      this.db
        .prepare(
          `INSERT INTO devices (uid, device_id, name, token, app_version, updated_at) VALUES (?, ?, ?, ?, ?, ?)
           ON CONFLICT (uid, device_id) DO UPDATE SET name = excluded.name, token = excluded.token,
           app_version = excluded.app_version, updated_at = excluded.updated_at`,
        )
        .bind(uid, device.id, device.name, device.token, device.appVersion, device.updatedAt),
    ]);
  }

  async deleteDevice(uid: string, id: string): Promise<void> {
    await this.db.prepare("DELETE FROM devices WHERE uid = ? AND device_id = ?").bind(uid, id).run();
  }

  async deleteToken(token: string): Promise<void> {
    await this.db.prepare("DELETE FROM devices WHERE token = ?").bind(token).run();
  }

  async countPush(uid: string, hour: number): Promise<number> {
    const [, row] = await this.db.batch<{ count: number }>([
      this.db.prepare("DELETE FROM push_usage WHERE hour < ?").bind(hour - 24),
      this.db
        .prepare(
          `INSERT INTO push_usage (uid, hour, count) VALUES (?, ?, 1)
           ON CONFLICT (uid, hour) DO UPDATE SET count = count + 1 RETURNING count`,
        )
        .bind(uid, hour),
    ]);
    return row.results[0]?.count ?? 1;
  }
}

let sender: { source: string; value: FcmSender | null } | null = null;

/** Built on first send, so a missing key only stops pushes, not device registration. */
function fcm(env: Env): FcmSender {
  if (sender?.source !== env.FCM_SERVICE_ACCOUNT) {
    let value: FcmSender | null = null;
    try {
      value = new FcmSender(env.FCM_SERVICE_ACCOUNT);
    } catch {
      value = null;
    }
    sender = { source: env.FCM_SERVICE_ACCOUNT, value };
  }
  if (!sender.value) throw new HttpError(503, "푸시 발송 설정이 아직 끝나지 않았어요");
  return sender.value;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    return handle(request, {
      store: new D1Store(env.DB),
      verify: (token) => verifyFirebaseToken(token, env.FIREBASE_PROJECT_ID),
      send: (token, data) => fcm(env).send(token, data),
      now: () => Date.now(),
      newId: () => crypto.randomUUID(),
    });
  },
} satisfies ExportedHandler<Env>;
