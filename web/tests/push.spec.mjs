import { test, expect } from "@playwright/test";
import { checkKoreanWords } from "./helpers.mjs";

// A native bridge that keeps rules, the inbox and saved files in memory.
async function nativeApp(page) {
  await page.addInitScript(() => {
    const ok = (data) => JSON.stringify({ ok: true, data });
    const fail = (error) => JSON.stringify({ ok: false, error });
    let rules = [];
    let inbox = [
      {
        id: 2,
        title: "택배 도착",
        body: "문 앞에 두었어요",
        sender: "거실 태블릿",
        data: { appName: "쇼핑" },
        receivedAt: 2000,
      },
      {
        id: 1,
        title: "회의 알림",
        body: "10분 뒤 시작",
        sender: "업무 휴대폰",
        data: {},
        receivedAt: 1000,
      },
    ];
    const state = {
      configured: true,
      deviceId: "phone-0001",
      deviceName: "내 휴대폰",
      registered: true,
      lastSyncAt: 1000,
      lastError: "",
      inboxEnabled: true,
    };
    const devices = () => [
      { id: "phone-0001", name: state.deviceName, current: true },
      { id: "tablet-0001", name: "거실 태블릿", updatedAt: 1000 },
    ];
    window.savedFiles = [];
    const emit = (name, detail) =>
      setTimeout(
        () => window.dispatchEvent(new CustomEvent(name, { detail })),
        10,
      );
    const handlers = {
      getPushState: () => state,
      listDevices: () => ({ ...state, devices: devices() }),
      renameDevice: (name) => {
        state.deviceName = name;
        return state;
      },
      setInboxEnabled: (value) => {
        state.inboxEnabled = value;
        return state;
      },
      listReceived: (keyword) => ({
        inboxEnabled: state.inboxEnabled,
        items: inbox.filter(
          (i) =>
            !keyword || `${i.title} ${i.body} ${i.sender}`.includes(keyword),
        ),
      }),
      deleteReceived: (id) => {
        inbox = inbox.filter((i) => i.id !== id);
        return {};
      },
      clearReceived: () => {
        inbox = [];
        return {};
      },
      exportRules: (ids, includeSecrets) => ({
        schemaVersion: 1,
        app: "NotiFlow",
        includeSecrets,
        rules: rules.filter((r) => ids.includes(r.id)),
      }),
      importRules: (text) => {
        const file = JSON.parse(text);
        if (file.app !== "NotiFlow")
          throw new Error("NotiFlow에서 내보낸 규칙 파일을 선택해 주세요");
        file.rules.forEach((r, i) =>
          rules.push({ ...r, id: 100 + rules.length + i }),
        );
        return { imported: file.rules.length };
      },
    };
    window.NotiFlowNative = {
      getAuthState: () => ok({ signedIn: true, displayName: "검증 계정" }),
      getShareState: () => ok({}),
      getUpdateState: () => ok({}),
      checkForUpdate: () => ok({}),
      isNotificationListenerEnabled: () => true,
      getServerState: () => ok({ status: "stopped" }),
      listRules: () => ok({ rules }),
      listLogs: () => ok({ logs: [] }),
      createRule: (json) => {
        const input = JSON.parse(json);
        rules.push({
          ...input,
          id: rules.length + 1,
          targetPackages: input.packageName ? [input.packageName] : [],
          actions:
            input.actionType === "push"
              ? [{ type: "notiflow.push", config: input.push }]
              : [{ type: "webhook.post", config: input.webhook }],
        });
        return ok({ ruleId: rules.length });
      },
      rpc: (method, argsJson) => {
        try {
          return ok(handlers[method](...JSON.parse(argsJson)));
        } catch (error) {
          return fail(error.message);
        }
      },
      saveTextFile: (name, content) => {
        window.savedFiles.push({ name, content });
        emit("notiflowFileSaved", { saved: true });
        return ok({});
      },
      openTextFile: () => {
        emit("notiflowFileOpened", { text: window.savedFiles.at(-1).content });
        return ok({});
      },
    };
  });
}

for (const width of [1440, 325]) {
  test(`push rule, inbox and rule backup at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    await nativeApp(page);
    await page.goto("/#/rules/new");
    await page.getByLabel("규칙 이름", { exact: true }).fill("택배 알림 전달");
    await page.getByRole("button", { name: /알림 수신/ }).click();
    await page
      .getByRole("button", { name: "내 다른 기기로", exact: true })
      .click();
    await expect(page.getByText("거실 태블릿", { exact: true })).toBeVisible();
    await expect(page.getByLabel("웹훅 URL", { exact: true })).toHaveCount(0);
    await page.getByText("거실 태블릿", { exact: true }).click();
    await checkKoreanWords(page);
    await page.getByRole("button", { name: "규칙 저장", exact: true }).click();
    await expect(page.getByText("선택한 기기 1대로 보내기")).toBeVisible();

    // A rule on received pushes cannot send them on again.
    await page.goto("/#/rules/new");
    await page.getByRole("button", { name: /다른 기기 푸시/ }).click();
    await expect(
      page.getByRole("button", { name: "내 다른 기기로", exact: true }),
    ).toBeDisabled();

    await page
      .getByRole("link", { name: "받은 알림", exact: true })
      .last()
      .click();
    await expect(page.getByText("택배 도착", { exact: true })).toBeVisible();
    await expect(page.getByText("거실 태블릿 · 쇼핑")).toBeVisible();
    await page.getByLabel("받은 알림 검색").fill("회의");
    await expect(page.getByText("택배 도착", { exact: true })).toHaveCount(0);
    await expect(page.getByText("회의 알림", { exact: true })).toBeVisible();
    await page.getByRole("button", { name: "회의 알림 삭제" }).click();
    await expect(page.getByText("찾는 알림이 없어요")).toBeVisible();
    await checkKoreanWords(page);
    await page.screenshot({
      path: `../docs/validation/inbox-${width}.png`,
      fullPage: true,
    });

    await page.goto("/#/settings");
    await expect(page.getByLabel("이 기기 이름", { exact: true })).toHaveValue(
      "내 휴대폰",
    );
    await expect(page.getByText("거실 태블릿", { exact: true })).toBeVisible();
    await page.getByRole("switch", { name: "받은 알림 보관" }).click();
    await expect(
      page.getByRole("switch", { name: "받은 알림 보관" }),
    ).toHaveAttribute("aria-checked", "false");
    await page
      .getByRole("button", { name: "규칙 내보내기", exact: true })
      .click();
    await page.getByLabel("웹훅 인증 토큰 포함").check();
    await expect(page.getByText("토큰이 평문으로")).toBeVisible();
    await page
      .getByRole("button", { name: "1개 내보내기", exact: true })
      .click();
    await expect(page.getByText("1개 규칙을 내보냈어요")).toBeVisible();
    expect(await page.evaluate(() => window.savedFiles[0].name)).toMatch(
      /^notiflow-rules-\d{8}-\d{6}\.json$/,
    );
    await page
      .getByRole("button", { name: "규칙 가져오기", exact: true })
      .click();
    await expect(page.getByText("1개 규칙을 가져왔어요")).toBeVisible();
    await checkKoreanWords(page);
    await page.screenshot({
      path: `../docs/validation/settings-push-${width}.png`,
      fullPage: true,
    });
  });
}
