// Request handling for the NotiFlow push relay. I/O is injected so tests run without Cloudflare.

export interface Device {
  id: string;
  name: string;
  token: string;
  appVersion: string;
  updatedAt: number;
}

export interface Store {
  listDevices(uid: string): Promise<Device[]>;
  saveDevice(uid: string, device: Device): Promise<void>;
  deleteDevice(uid: string, id: string): Promise<void>;
  deleteToken(token: string): Promise<void>;
  /** Adds one to the uid's counter for this hour and returns the new count. */
  countPush(uid: string, hour: number): Promise<number>;
}

export type SendResult = "sent" | "unregistered" | "failed";

export interface Deps {
  store: Store;
  /** Returns the Firebase uid of a valid ID token, or null. */
  verify(idToken: string): Promise<string | null>;
  send(token: string, data: Record<string, string>): Promise<SendResult>;
  now(): number;
  newId(): string;
}

export const LIMITS = {
  devices: 20,
  pushesPerHour: 300,
  title: 200,
  body: 2000,
  dataKeys: 8,
  dataValue: 500,
  requestBytes: 16 * 1024,
};

const deviceId = /^[A-Za-z0-9_-]{8,64}$/;
const dataKey = /^[A-Za-z][A-Za-z0-9_]{0,39}$/;
// Keys the relay sets itself; senders cannot override them.
const reserved = new Set(["type", "id", "fromDevice", "fromName", "title", "body", "sentAt"]);

export class HttpError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });

async function readJson(request: Request): Promise<Record<string, unknown>> {
  const text = await request.text();
  if (new TextEncoder().encode(text).length > LIMITS.requestBytes)
    throw new HttpError(413, "요청이 너무 커요");
  try {
    const value = JSON.parse(text);
    if (value && typeof value === "object" && !Array.isArray(value)) return value;
  } catch {
    // fall through
  }
  throw new HttpError(400, "JSON 객체로 요청해 주세요");
}

function text(value: unknown, name: string, max: number, required = true): string {
  if (value === undefined || value === null || value === "") {
    if (required) throw new HttpError(400, `${name}을(를) 입력해 주세요`);
    return "";
  }
  if (typeof value !== "string") throw new HttpError(400, `${name} 형식을 확인해 주세요`);
  const trimmed = value.trim();
  if (required && !trimmed) throw new HttpError(400, `${name}을(를) 입력해 주세요`);
  if ([...trimmed].length > max) throw new HttpError(400, `${name}은(는) ${max}자까지 보낼 수 있어요`);
  return trimmed;
}

function id(value: unknown): string {
  if (typeof value !== "string" || !deviceId.test(value))
    throw new HttpError(400, "기기 ID 형식을 확인해 주세요");
  return value;
}

const publicDevice = (d: Device) => ({
  id: d.id,
  name: d.name,
  appVersion: d.appVersion,
  updatedAt: d.updatedAt,
});

export async function handle(request: Request, deps: Deps): Promise<Response> {
  try {
    const url = new URL(request.url);
    if (url.pathname === "/health" && request.method === "GET") return json(200, { ok: true });
    if (!url.pathname.startsWith("/v1/")) throw new HttpError(404, "찾을 수 없는 경로예요");

    const header = request.headers.get("Authorization") ?? "";
    const idToken = header.startsWith("Bearer ") ? header.slice(7).trim() : "";
    const uid = idToken ? await deps.verify(idToken) : null;
    if (!uid) throw new HttpError(401, "Google 계정으로 다시 로그인해 주세요");

    const devicePath = /^\/v1\/devices\/([^/]+)$/.exec(url.pathname);
    if (url.pathname === "/v1/devices" && request.method === "GET") {
      const devices = await deps.store.listDevices(uid);
      return json(200, { devices: devices.map(publicDevice) });
    }
    if (devicePath && request.method === "PUT") {
      const body = await readJson(request);
      const device: Device = {
        id: id(decodeURIComponent(devicePath[1])),
        name: text(body.name, "기기 이름", 60),
        token: text(body.token, "푸시 토큰", 4096),
        appVersion: text(body.appVersion, "앱 버전", 40, false),
        updatedAt: deps.now(),
      };
      const existing = await deps.store.listDevices(uid);
      if (!existing.some((d) => d.id === device.id) && existing.length >= LIMITS.devices)
        throw new HttpError(409, `기기는 ${LIMITS.devices}대까지 등록할 수 있어요`);
      await deps.store.saveDevice(uid, device);
      return json(200, { device: publicDevice(device) });
    }
    if (devicePath && request.method === "DELETE") {
      await deps.store.deleteDevice(uid, id(decodeURIComponent(devicePath[1])));
      return json(200, {});
    }
    if (url.pathname === "/v1/push" && request.method === "POST") return await push(uid, request, deps);
    throw new HttpError(404, "찾을 수 없는 경로예요");
  } catch (error) {
    if (error instanceof HttpError) return json(error.status, { error: error.message });
    return json(500, { error: "푸시 중계 서버에서 처리하지 못했어요" });
  }
}

async function push(uid: string, request: Request, deps: Deps): Promise<Response> {
  const body = await readJson(request);
  const from = id(body.from);
  const title = text(body.title, "제목", LIMITS.title, false);
  const message = text(body.body, "본문", LIMITS.body, false);
  if (!title && !message) throw new HttpError(400, "제목이나 본문을 입력해 주세요");

  let targets: string[] | null = null;
  if (body.targets !== undefined && body.targets !== null) {
    if (!Array.isArray(body.targets) || body.targets.length > LIMITS.devices)
      throw new HttpError(400, "받을 기기 목록을 확인해 주세요");
    targets = body.targets.map(id);
  }

  const extra: Record<string, string> = {};
  if (body.data !== undefined) {
    const data = body.data;
    if (!data || typeof data !== "object" || Array.isArray(data))
      throw new HttpError(400, "추가 데이터 형식을 확인해 주세요");
    const entries = Object.entries(data as Record<string, unknown>);
    if (entries.length > LIMITS.dataKeys) throw new HttpError(400, "추가 데이터가 너무 많아요");
    for (const [key, value] of entries) {
      if (!dataKey.test(key) || reserved.has(key) || typeof value !== "string" || value.length > LIMITS.dataValue)
        throw new HttpError(400, "추가 데이터 형식을 확인해 주세요");
      extra[key] = value;
    }
  }

  const devices = await deps.store.listDevices(uid);
  const sender = devices.find((d) => d.id === from);
  if (!sender) throw new HttpError(403, "이 기기를 먼저 등록해 주세요");
  const recipients = devices.filter((d) => d.id !== from && (targets === null || targets.includes(d.id)));
  if (!recipients.length) throw new HttpError(404, "받을 기기가 없어요. 다른 기기에서 NotiFlow에 로그인해 주세요");

  const hour = Math.floor(deps.now() / 3_600_000);
  if ((await deps.store.countPush(uid, hour)) > LIMITS.pushesPerHour)
    throw new HttpError(429, "한 시간에 보낼 수 있는 푸시를 모두 썼어요. 잠시 후 다시 시도해 주세요");

  const data = {
    ...extra,
    type: "notiflow.push",
    id: deps.newId(),
    fromDevice: sender.id,
    fromName: sender.name,
    title,
    body: message,
    sentAt: String(deps.now()),
  };
  let sent = 0,
    failed = 0,
    removed = 0;
  for (const device of recipients) {
    const result = await deps.send(device.token, data);
    if (result === "sent") sent++;
    else if (result === "unregistered") {
      removed++;
      await deps.store.deleteToken(device.token);
    } else failed++;
  }
  if (!sent && !failed && removed) throw new HttpError(404, "받을 기기의 등록이 만료됐어요. 그 기기에서 NotiFlow를 열어 주세요");
  return json(failed && !sent ? 502 : 200, { id: data.id, sent, failed, removed });
}
