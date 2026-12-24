import { useCallback, useEffect, useState } from "react";
import {
  Download,
  FileUp,
  Inbox,
  RefreshCw,
  Smartphone,
  Trash2,
  TriangleAlert,
} from "lucide-react";
import { call, useFlow } from "./store.jsx";
import { Field, Modal } from "./components.jsx";

/** Resolves with the detail of the next native event of this name. */
function nextEvent(name) {
  return new Promise((resolve) => {
    const handler = (event) => {
      window.removeEventListener(name, handler);
      resolve(event.detail || {});
    };
    window.addEventListener(name, handler);
  });
}

const stamp = () => {
  const d = new Date(),
    p = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`;
};

const time = (ts) =>
  ts
    ? new Intl.DateTimeFormat("ko-KR", {
        month: "short",
        day: "numeric",
        hour: "2-digit",
        minute: "2-digit",
      }).format(ts)
    : "";

function Switch({ label, checked, disabled, onChange }) {
  return (
    <button
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={onChange}
      className={`relative h-7 w-12 shrink-0 rounded-full border-4 border-transparent transition disabled:opacity-50 ${checked ? "bg-primary" : "bg-line"}`}
    >
      <span
        className={`absolute left-0 top-0 size-5 rounded-full shadow-sm transition-transform ${checked ? "translate-x-5 bg-on-primary" : "bg-muted"}`}
      />
    </button>
  );
}

export function DevicesPanel() {
  const { native, remote, notify } = useFlow();
  const available = native || remote;
  const [state, setState] = useState(null);
  const [devices, setDevices] = useState(null);
  const [error, setError] = useState("");
  const [name, setName] = useState("");
  const [nameDirty, setNameDirty] = useState(false);
  const [busy, setBusy] = useState(false);
  const load = useCallback(async () => {
    if (!available) return;
    try {
      const pushState = await call("getPushState");
      setState(pushState);
      if (!pushState.configured) return;
      const data = await call("listDevices");
      setState(data);
      setDevices(data.devices || []);
      setError("");
    } catch (err) {
      setError(err.message);
    }
  }, [available]);
  useEffect(() => {
    load();
  }, [load]);
  useEffect(() => {
    if (!nameDirty && state?.deviceName) setName(state.deviceName);
  }, [state?.deviceName, nameDirty]);
  async function run(action, done) {
    setBusy(true);
    try {
      await action();
      await load();
      if (done) notify(done);
    } catch (err) {
      notify(err.message, "error");
    } finally {
      setBusy(false);
    }
  }
  const others = (devices || []).filter((d) => !d.current);
  return (
    <section className="panel">
      <div className="flex items-start gap-3">
        <span className="rounded-xl bg-accent p-2.5 text-primary">
          <Smartphone size={22} />
        </span>
        <div className="min-w-0 flex-1">
          <h2 className="text-base font-bold">내 기기</h2>
          <p className="mt-2 text-sm leading-7 text-muted">
            같은 Google 계정으로 로그인한 NotiFlow 기기끼리 알림을 주고받아요
          </p>
        </div>
        {available && (
          <button
            className="icon-btn shrink-0"
            aria-label="기기 목록 새로고침"
            disabled={busy}
            onClick={() => run(load)}
          >
            <RefreshCw size={18} />
          </button>
        )}
      </div>
      {!available ? (
        <p className="mt-5 text-sm text-muted">
          Android 앱에서 설정할 수 있어요
        </p>
      ) : state && !state.configured ? (
        <p className="mt-5 rounded-xl bg-warning-surface p-3 text-xs leading-6 text-warning">
          이 빌드에는 푸시 중계 서버가 설정되어 있지 않아요
        </p>
      ) : (
        <div className="mt-5 space-y-4">
          <form
            className="flex items-end gap-2"
            onSubmit={(e) => {
              e.preventDefault();
              run(async () => {
                await call("renameDevice", name);
                setNameDirty(false);
              }, "기기 이름을 저장했어요");
            }}
          >
            <Field label="이 기기 이름" className="min-w-0 flex-1">
              {(props) => (
                <input
                  {...props}
                  className="field"
                  maxLength={60}
                  value={name}
                  onChange={(e) => {
                    setName(e.target.value);
                    setNameDirty(true);
                  }}
                />
              )}
            </Field>
            <button
              className="btn-secondary shrink-0"
              disabled={busy || !nameDirty || !name.trim()}
            >
              저장
            </button>
          </form>
          {state?.lastError ? (
            <div
              role="alert"
              className="flex items-center gap-3 rounded-xl bg-danger-surface p-3 text-xs text-danger"
            >
              <span className="min-w-0 flex-1">{state.lastError}</span>
              <button
                className="btn-secondary shrink-0"
                disabled={busy}
                onClick={() =>
                  run(() => call("registerDevice"), "이 기기를 등록했어요")
                }
              >
                다시 등록
              </button>
            </div>
          ) : (
            state && (
              <p className="text-xs text-muted">
                {state.registered
                  ? `푸시를 받을 수 있어요 · ${time(state.lastSyncAt)} 등록`
                  : "등록하고 있어요. 잠시 후 새로고침해 주세요"}
              </p>
            )
          )}
          {error && (
            <p role="alert" className="text-xs text-danger">
              {error}
            </p>
          )}
          {devices && (
            <div>
              <h3 className="mb-2 text-sm font-semibold">다른 기기</h3>
              {others.length ? (
                <ul className="space-y-2">
                  {others.map((device) => (
                    <li
                      key={device.id}
                      className="flex min-h-12 items-center gap-3 rounded-xl border border-line px-4 text-sm"
                    >
                      <span className="min-w-0 flex-1">
                        <span className="block truncate">{device.name}</span>
                        <span className="text-xs text-muted">
                          {device.appVersion && `v${device.appVersion} · `}
                          {time(device.updatedAt)}
                        </span>
                      </span>
                      <button
                        className="icon-btn shrink-0 text-muted hover:text-danger"
                        aria-label={`${device.name} 목록에서 빼기`}
                        disabled={busy}
                        onClick={() =>
                          run(
                            () => call("removeDevice", device.id),
                            "기기를 목록에서 뺐어요",
                          )
                        }
                      >
                        <Trash2 size={17} />
                      </button>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className="text-xs leading-6 text-muted">
                  다른 기기에서 같은 계정으로 로그인하면 여기에 나타나요
                </p>
              )}
            </div>
          )}
        </div>
      )}
    </section>
  );
}

export function InboxPanel() {
  const { native, remote, notify } = useFlow();
  const available = native || remote;
  const [enabled, setEnabled] = useState(null);
  useEffect(() => {
    if (!available) return;
    Promise.resolve()
      .then(() => call("getPushState"))
      .then((s) => setEnabled(s.inboxEnabled))
      .catch(() => setEnabled(null));
  }, [available]);
  return (
    <section className="panel">
      <div className="flex items-start gap-3">
        <span className="rounded-xl bg-accent p-2.5 text-primary">
          <Inbox size={22} />
        </span>
        <div className="min-w-0 flex-1">
          <h2 className="text-base font-bold">받은 알림 보관</h2>
          <p className="mt-2 text-sm leading-7 text-muted">
            다른 기기에서 받은 푸시를 이 기기에 최대 500건, 30일 동안 보관해요
          </p>
        </div>
        <Switch
          label="받은 알림 보관"
          checked={Boolean(enabled)}
          disabled={enabled === null}
          onChange={async () => {
            try {
              const next = await call("setInboxEnabled", !enabled);
              setEnabled(next.inboxEnabled);
              notify(
                next.inboxEnabled
                  ? "받은 알림을 보관해요"
                  : "받은 알림을 보관하지 않아요. 이미 보관한 알림은 남아 있어요",
              );
            } catch (err) {
              notify(err.message, "error");
            }
          }}
        />
      </div>
    </section>
  );
}

export function BackupPanel() {
  const { native, remote, rules, refresh, notify } = useFlow();
  const available = native || remote;
  const [exporting, setExporting] = useState(false);
  const [busy, setBusy] = useState(false);
  const [selected, setSelected] = useState([]);
  const [secrets, setSecrets] = useState(false);
  const close = useCallback(() => setExporting(false), []);
  async function imported(text) {
    const result = await call("importRules", text);
    await refresh();
    notify(`${result.imported}개 규칙을 가져왔어요`);
  }
  async function exportRules() {
    setBusy(true);
    try {
      const data = await call("exportRules", selected, secrets);
      const content = JSON.stringify(data, null, 2);
      const name = `notiflow-rules-${stamp()}.json`;
      if (native) {
        const saved = nextEvent("notiflowFileSaved");
        call("saveTextFile", name, content);
        const result = await saved;
        if (result.error) throw new Error(result.error);
        if (result.cancelled) return;
      } else {
        const url = URL.createObjectURL(
          new Blob([content], { type: "application/json" }),
        );
        const link = Object.assign(document.createElement("a"), {
          href: url,
          download: name,
        });
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
      }
      setExporting(false);
      notify(`${selected.length}개 규칙을 내보냈어요`);
    } catch (err) {
      notify(err.message, "error");
    } finally {
      setBusy(false);
    }
  }
  async function importNative() {
    setBusy(true);
    try {
      const opened = nextEvent("notiflowFileOpened");
      call("openTextFile");
      const result = await opened;
      if (result.error) throw new Error(result.error);
      if (!result.cancelled) await imported(result.text);
    } catch (err) {
      notify(err.message, "error");
    } finally {
      setBusy(false);
    }
  }
  async function importBrowser(file) {
    if (!file) return;
    setBusy(true);
    try {
      // The phone's remote server accepts request bodies up to 256 KB.
      if (file.size > 240 * 1024)
        throw new Error(
          "원격 편집에서는 240KB까지 가져올 수 있어요. 휴대폰 앱에서 가져와 주세요",
        );
      await imported(await file.text());
    } catch (err) {
      notify(err.message, "error");
    } finally {
      setBusy(false);
    }
  }
  return (
    <section className="panel">
      <h2 className="text-base font-bold">규칙 내보내기와 가져오기</h2>
      <p className="mt-2 text-sm leading-7 text-muted">
        규칙을 JSON 파일로 저장하고, 다른 기기에서 새 규칙으로 가져와요.
        가져오기는 기존 규칙을 바꾸지 않아요
      </p>
      <div className="mt-5 flex flex-wrap gap-2">
        <button
          className="btn-secondary"
          disabled={!available || busy || !rules.length}
          onClick={() => {
            setSelected(rules.map((r) => r.id));
            setSecrets(false);
            setExporting(true);
          }}
        >
          <Download size={17} />
          규칙 내보내기
        </button>
        {native ? (
          <button
            className="btn-secondary"
            disabled={busy}
            onClick={importNative}
          >
            <FileUp size={17} />
            규칙 가져오기
          </button>
        ) : (
          <label
            className={`btn-secondary cursor-pointer ${!available || busy ? "pointer-events-none opacity-60" : ""}`}
          >
            <FileUp size={17} />
            규칙 가져오기
            <input
              type="file"
              accept=".json,application/json"
              className="sr-only"
              disabled={!available || busy}
              onChange={(e) => {
                importBrowser(e.target.files?.[0]);
                e.target.value = "";
              }}
            />
          </label>
        )}
      </div>
      {!available && (
        <p className="mt-3 text-xs text-muted">
          Android 앱이나 원격 편집에서 사용할 수 있어요
        </p>
      )}
      {exporting && (
        <Modal
          title="내보낼 규칙 선택"
          onClose={close}
          footer={
            <>
              <button className="btn-secondary" onClick={close}>
                취소
              </button>
              <button
                className="btn-primary"
                disabled={busy || !selected.length}
                onClick={exportRules}
              >
                <Download size={17} />
                {selected.length}개 내보내기
              </button>
            </>
          }
        >
          <div className="mb-3 flex gap-2">
            <button
              className="btn-secondary min-h-9 px-3 text-xs"
              onClick={() => setSelected(rules.map((r) => r.id))}
            >
              전체 선택
            </button>
            <button
              className="btn-secondary min-h-9 px-3 text-xs"
              onClick={() => setSelected([])}
            >
              전체 해제
            </button>
          </div>
          <ul className="space-y-2">
            {rules.map((rule) => (
              <li key={rule.id}>
                <label className="flex min-h-11 cursor-pointer items-center gap-3 rounded-xl border border-line px-3">
                  <input
                    type="checkbox"
                    className="size-4 accent-[var(--color-primary)]"
                    checked={selected.includes(rule.id)}
                    onChange={() =>
                      setSelected((s) =>
                        s.includes(rule.id)
                          ? s.filter((id) => id !== rule.id)
                          : [...s, rule.id],
                      )
                    }
                  />
                  <span className="min-w-0 flex-1 truncate">{rule.name}</span>
                </label>
              </li>
            ))}
          </ul>
          <label className="mt-4 flex cursor-pointer items-center gap-3">
            <input
              type="checkbox"
              className="size-4 accent-[var(--color-primary)]"
              checked={secrets}
              onChange={(e) => setSecrets(e.target.checked)}
            />
            웹훅 인증 토큰 포함
          </label>
          {secrets && (
            <p
              role="alert"
              className="mt-3 flex gap-2 rounded-xl bg-warning-surface p-3 text-xs leading-6 text-warning"
            >
              <TriangleAlert size={16} className="mt-1 shrink-0" />
              파일에 토큰이 평문으로 들어가요. 안전한 곳에만 보관해 주세요
            </p>
          )}
        </Modal>
      )}
    </section>
  );
}
