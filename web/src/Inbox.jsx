import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { Inbox as InboxIcon, Search, Smartphone, Trash2 } from "lucide-react";
import { call, useFlow } from "./store.jsx";
import { Empty, Modal, Skeleton } from "./components.jsx";
import { ErrorState } from "./RuleScreens.jsx";

const time = (ts) =>
  new Intl.DateTimeFormat("ko-KR", {
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  }).format(ts);

export default function Inbox() {
  const { native, remote, notify } = useFlow();
  const available = native || remote;
  const [keyword, setKeyword] = useState("");
  const [query, setQuery] = useState("");
  const [state, setState] = useState({ loading: available, items: [] });
  const [clearing, setClearing] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setQuery(keyword.trim()), 300);
    return () => clearTimeout(timer);
  }, [keyword]);
  const load = useCallback(async () => {
    if (!available) return;
    try {
      const data = await call("listReceived", query, 200);
      setState({ items: data.items || [], inboxEnabled: data.inboxEnabled });
    } catch (err) {
      setState((s) => ({ ...s, loading: false, error: err.message }));
    }
  }, [available, query]);
  useEffect(() => {
    load();
    if (!available) return;
    const timer = setInterval(() => {
      if (document.visibilityState === "visible") load();
    }, 5000);
    return () => clearInterval(timer);
  }, [available, load]);
  async function remove(id) {
    try {
      await call("deleteReceived", id);
      await load();
    } catch (err) {
      notify(err.message, "error");
    }
  }
  const closeClear = useCallback(() => setClearing(false), []);
  async function clearAll() {
    setBusy(true);
    try {
      await call("clearReceived");
      await load();
      setClearing(false);
      notify("받은 알림을 모두 지웠어요");
    } catch (err) {
      notify(err.message, "error");
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <div className="shrink-0 px-5 pt-6 sm:px-8 xl:px-12">
        <div className="flex items-center gap-2 border-b border-line pb-4">
          <label className="relative flex min-w-0 flex-1 items-center">
            <Search
              size={17}
              aria-hidden="true"
              className="pointer-events-none absolute left-3 text-muted"
            />
            <input
              type="search"
              className="field pl-10"
              aria-label="받은 알림 검색"
              placeholder="제목, 본문, 보낸 기기 검색"
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
              disabled={!available}
            />
          </label>
          <button
            className="btn-secondary shrink-0"
            disabled={!available || !state.items.length}
            onClick={() => setClearing(true)}
          >
            <Trash2 size={16} />
            전체 삭제
          </button>
        </div>
        {state.inboxEnabled === false && (
          <p
            role="status"
            className="mt-4 rounded-xl bg-warning-surface p-3 text-xs leading-6 text-warning"
          >
            받은 알림 보관이 꺼져 있어요. 새 푸시는 알림으로만 표시돼요.{" "}
            <Link to="/settings" className="font-semibold underline">
              설정에서 켜기
            </Link>
          </p>
        )}
      </div>
      <div
        data-ui-audit-scroll-root
        className="flex min-h-0 flex-1 flex-col overflow-y-auto px-5 py-5 sm:px-8 xl:px-12"
      >
        {!available ? (
          <Empty icon={InboxIcon} title="Android 앱에서 확인할 수 있어요">
            다른 기기에서 보낸 푸시는 휴대폰 앱이나 원격 편집에서 볼 수 있어요
          </Empty>
        ) : state.error ? (
          <ErrorState error={state.error} retry={load} />
        ) : state.loading ? (
          <Skeleton />
        ) : !state.items.length ? (
          <Empty
            icon={InboxIcon}
            title={query ? "찾는 알림이 없어요" : "아직 받은 알림이 없어요"}
          >
            {query
              ? "다른 검색어로 찾아보세요"
              : "다른 기기에서 ‘내 다른 기기로’ 규칙을 만들면 여기에 쌓여요"}
          </Empty>
        ) : (
          <div className="space-y-3 pb-6">
            {state.items.map((item) => (
              <article
                key={item.id}
                className="rounded-2xl border border-line bg-surface p-5"
              >
                <div className="flex items-start gap-3">
                  <span className="mt-0.5 text-primary">
                    <Smartphone size={20} />
                  </span>
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <strong className="min-w-0 break-words text-sm">
                        {item.title || "제목 없음"}
                      </strong>
                      <time className="text-xs text-muted">
                        {time(item.receivedAt)}
                      </time>
                    </div>
                    {item.body && (
                      <p className="mt-2 whitespace-pre-wrap break-words text-sm leading-6">
                        {item.body}
                      </p>
                    )}
                    <p className="mt-2 truncate text-xs leading-6 text-muted">
                      {[item.sender, item.data?.appName]
                        .filter(Boolean)
                        .join(" · ")}
                    </p>
                  </div>
                  <button
                    className="icon-btn shrink-0 text-muted hover:text-danger"
                    aria-label={`${item.title || "받은 알림"} 삭제`}
                    onClick={() => remove(item.id)}
                  >
                    <Trash2 size={17} />
                  </button>
                </div>
              </article>
            ))}
          </div>
        )}
      </div>
      {clearing && (
        <Modal
          title="받은 알림을 모두 지울까요?"
          onClose={closeClear}
          footer={
            <>
              <button className="btn-secondary" onClick={closeClear}>
                유지하기
              </button>
              <button className="btn-danger" disabled={busy} onClick={clearAll}>
                모두 지우기
              </button>
            </>
          }
        >
          이 기기에 보관한 받은 알림이 모두 삭제됩니다
        </Modal>
      )}
    </>
  );
}
