import { test } from "node:test";
import assert from "node:assert/strict";
import { handle, LIMITS, type Deps, type Device, type SendResult } from "../src/app.ts";

function setup(options: { send?: (token: string) => SendResult } = {}) {
  const rows = new Map<string, Device & { uid: string }>();
  const usage = new Map<string, number>();
  const sent: { token: string; data: Record<string, string> }[] = [];
  const deps: Deps = {
    store: {
      async listDevices(uid) {
        return [...rows.values()].filter((d) => d.uid === uid);
      },
      async saveDevice(uid, device) {
        for (const [key, row] of rows) if (row.token === device.token && key !== `${uid}/${device.id}`) rows.delete(key);
        rows.set(`${uid}/${device.id}`, { ...device, uid });
      },
      async deleteDevice(uid, id) {
        rows.delete(`${uid}/${id}`);
      },
      async deleteToken(token) {
        for (const [key, row] of rows) if (row.token === token) rows.delete(key);
      },
      async countPush(uid, hour) {
        const key = `${uid}/${hour}`;
        usage.set(key, (usage.get(key) ?? 0) + 1);
        return usage.get(key)!;
      },
    },
    verify: async (token) => (token.startsWith("uid-") ? token : null),
    send: async (token, data) => {
      sent.push({ token, data });
      return options.send?.(token) ?? "sent";
    },
    now: () => 1_000_000,
    newId: () => "push-1",
  };
  const call = (method: string, path: string, uid: string | null, body?: unknown) =>
    handle(
      new Request(`https://relay.example.com${path}`, {
        method,
        headers: uid ? { Authorization: `Bearer ${uid}` } : {},
        body: body === undefined ? undefined : JSON.stringify(body),
      }),
      deps,
    );
  const register = (uid: string, id: string, token = `token-${id}`) =>
    call("PUT", `/v1/devices/${id}`, uid, { name: `기기 ${id}`, token, appVersion: "2.6.0" });
  return { call, register, rows, sent };
}

test("requests without a valid Firebase token are rejected", async () => {
  const { call } = setup();
  assert.equal((await call("GET", "/v1/devices", null)).status, 401);
  assert.equal((await call("GET", "/v1/devices", "bad")).status, 401);
  assert.equal((await call("GET", "/health", null)).status, 200);
});

test("devices are listed per account without tokens", async () => {
  const { call, register } = setup();
  assert.equal((await register("uid-a", "phone-aaaa")).status, 200);
  await register("uid-b", "phone-bbbb");
  const body = (await (await call("GET", "/v1/devices", "uid-a")).json()) as { devices: Record<string, unknown>[] };
  assert.deepEqual(body.devices.map((d) => d.id), ["phone-aaaa"]);
  assert.equal(body.devices[0].token, undefined);
});

test("a token registered again moves to the new owner", async () => {
  const { register, rows } = setup();
  await register("uid-a", "phone-aaaa", "shared-token");
  await register("uid-b", "phone-bbbb", "shared-token");
  assert.deepEqual([...rows.keys()], ["uid-b/phone-bbbb"]);
});

test("push reaches the other devices of the same account only", async () => {
  const { call, register, sent } = setup();
  await register("uid-a", "phone-aaaa");
  await register("uid-a", "tablet-aaaa");
  await register("uid-b", "phone-bbbb");
  const response = await call("POST", "/v1/push", "uid-a", {
    from: "phone-aaaa",
    title: "택배",
    body: "도착했어요",
    data: { packageName: "com.example.app" },
  });
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { id: "push-1", sent: 1, failed: 0, removed: 0 });
  assert.deepEqual(sent.map((s) => s.token), ["token-tablet-aaaa"]);
  assert.equal(sent[0].data.fromName, "기기 phone-aaaa");
  assert.equal(sent[0].data.type, "notiflow.push");
  assert.equal(sent[0].data.packageName, "com.example.app");
});

test("push targets are limited to the account and senders cannot override reserved keys", async () => {
  const { call, register, sent } = setup();
  await register("uid-a", "phone-aaaa");
  await register("uid-a", "tablet-aaaa");
  await register("uid-b", "phone-bbbb");
  assert.equal(
    (await call("POST", "/v1/push", "uid-a", { from: "phone-aaaa", body: "x", targets: ["phone-bbbb"] })).status,
    404,
  );
  assert.equal(
    (await call("POST", "/v1/push", "uid-a", { from: "phone-aaaa", body: "x", data: { fromName: "가짜" } })).status,
    400,
  );
  assert.equal((await call("POST", "/v1/push", "uid-a", { from: "phone-bbbb", body: "x" })).status, 403);
  assert.equal(sent.length, 0);
});

test("unregistered tokens are removed", async () => {
  const { call, register, rows } = setup({ send: () => "unregistered" });
  await register("uid-a", "phone-aaaa");
  await register("uid-a", "tablet-aaaa");
  const response = await call("POST", "/v1/push", "uid-a", { from: "phone-aaaa", body: "x" });
  assert.equal(response.status, 404);
  assert.deepEqual([...rows.keys()], ["uid-a/phone-aaaa"]);
});

test("the hourly push limit and payload limits apply", async () => {
  const { call, register } = setup();
  await register("uid-a", "phone-aaaa");
  await register("uid-a", "tablet-aaaa");
  assert.equal(
    (await call("POST", "/v1/push", "uid-a", { from: "phone-aaaa", body: "x".repeat(LIMITS.body + 1) })).status,
    400,
  );
  for (let i = 0; i < LIMITS.pushesPerHour; i++)
    assert.equal((await call("POST", "/v1/push", "uid-a", { from: "phone-aaaa", body: "x" })).status, 200);
  assert.equal((await call("POST", "/v1/push", "uid-a", { from: "phone-aaaa", body: "x" })).status, 429);
});

test("an account can register at most the device limit", async () => {
  const { register } = setup();
  for (let i = 0; i < LIMITS.devices; i++) assert.equal((await register("uid-a", `device-${String(i).padStart(4, "0")}`)).status, 200);
  assert.equal((await register("uid-a", "device-extra")).status, 409);
  assert.equal((await register("uid-a", "device-0000")).status, 200);
});
