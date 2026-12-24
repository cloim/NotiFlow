import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, rmSync } from "node:fs";
import path from "node:path";
import os from "node:os";
import { fileURLToPath, pathToFileURL } from "node:url";

const SITE = "http://127.0.0.1:4186/";
const ROUTES = ["rules", "rules/new", "logs", "settings"];
const VIEWPORTS = ["1440x900", "390x844", "325x667"];

/** Measures every route in ego-browser; the shared audit script runs only inside its Node.js. */
export function runLayoutAudit() {
  const project = path.resolve(fileURLToPath(new URL("..", import.meta.url)));
  const output = path.resolve(project, "../docs/validation");
  const report = path.join(output, "layout-audit.json");
  mkdirSync(output, { recursive: true });
  rmSync(report, { force: true }); // A failed run must not leave the previous result behind.
  const audit = path.join(
    os.homedir(),
    ".agents/skills/balance-ui-ux-rules/scripts/ui-audit.mjs",
  );
  const args = [
    ...ROUTES.flatMap((route) => ["--url", `${SITE}?preview=1#/${route}`]),
    ...VIEWPORTS.flatMap((viewport) => ["--viewport", viewport]),
  ];
  // The script sees neither our environment nor our working directory, so inputs are written into it.
  // The space is finished only after a result: on an API error or user takeover ego-browser must be left alone.
  const script = `
await fetch(${JSON.stringify(SITE)});
const { writeFile } = await import("node:fs/promises");
const { run } = await import(${JSON.stringify(pathToFileURL(audit).href)});
const task = await createTaskSpace(${JSON.stringify(`notiflow layout audit ${Date.now()}`)});
const result = await run(${JSON.stringify(args)}, task);
await writeFile(${JSON.stringify(report)}, JSON.stringify(result, null, 2));
await task.finish({ keep: [] });
`;
  try {
    execFileSync("ego-browser", ["nodejs"], {
      input: script,
      encoding: "utf-8",
      timeout: 90000,
    });
  } catch (error) {
    if (error.code === "ENOENT")
      throw new Error("레이아웃 검사에 필요한 ego-browser를 설치해 주세요");
    throw error;
  }
  const { exitCode, summary, results } = JSON.parse(
    readFileSync(report, "utf-8"),
  );
  if (exitCode !== 0) {
    const errors = results.flatMap(({ url, viewport, findings }) =>
      findings
        .filter(({ severity }) => severity === "error")
        .map(
          ({ code, detail }) =>
            `${url} @ ${viewport.width}x${viewport.height} ${code}: ${detail}`,
        ),
    );
    throw new Error(`레이아웃 오류 ${summary.errors}건\n${errors.join("\n")}`);
  }
  return summary;
}
if (
  process.argv[1] &&
  path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)
)
  console.log(runLayoutAudit());
