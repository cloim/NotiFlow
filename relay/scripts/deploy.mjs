// Deploys the relay. With --service-account <key.json>, also uploads that key as the
// FCM_SERVICE_ACCOUNT secret. The key never reaches stdout or the command line: it goes
// through a temporary secrets file that is deleted right after the upload.
// --without-key sets a placeholder for the very first deploy: devices can register,
// and pushes answer 503 until the real key is uploaded.
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const PROJECT_ID = "notiflow-s07142";
const args = process.argv.slice(2);
const option = (name) => {
  const index = args.indexOf(name);
  return index >= 0 ? args[index + 1] : undefined;
};
const profile = option("--profile");
const keyPath = option("--service-account");
const withoutKey = args.includes("--without-key");

function fail(message) {
  console.error(`배포 중단: ${message}`);
  process.exit(1);
}

let dir;
const deployArgs = ["deploy", ...(profile ? ["--profile", profile] : [])];
if (keyPath) {
  let key;
  try {
    key = JSON.parse(readFileSync(keyPath, "utf8"));
  } catch {
    fail("서비스 계정 키 파일을 JSON으로 읽지 못했어요");
  }
  if (key.type !== "service_account" || !key.client_email || !key.private_key)
    fail("Firebase 서비스 계정 키 파일이 아니에요");
  if (key.project_id !== PROJECT_ID)
    fail(`다른 프로젝트의 키예요. ${PROJECT_ID} 프로젝트에서 받은 키를 사용해 주세요`);
  writeSecret(JSON.stringify(key));
} else if (withoutKey) writeSecret("unset");

function writeSecret(value) {
  dir = mkdtempSync(join(tmpdir(), "notiflow-relay-"));
  const secrets = join(dir, "secrets.json");
  writeFileSync(secrets, JSON.stringify({ FCM_SERVICE_ACCOUNT: value }), {
    mode: 0o600,
  });
  deployArgs.push("--secrets-file", secrets);
}

try {
  // Windows runs cf through its .cmd shim, which needs a shell; every argument is quoted.
  const command = ["cf", ...deployArgs.map((a) => `"${a}"`)].join(" ");
  const result = spawnSync(command, { stdio: "inherit", shell: true });
  process.exitCode = result.status ?? 1;
} finally {
  if (dir) rmSync(dir, { recursive: true, force: true });
}
