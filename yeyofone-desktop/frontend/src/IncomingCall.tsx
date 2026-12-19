import { useEffect, useRef } from "react";
import { listen } from "@tauri-apps/api/event";
import { useCalls } from "./useCalls";
import { useAccounts } from "./useAccounts";
import { callLabel } from "./calls";
import { callName, initials, waitingCall } from "./callGroup";
import { BigButton } from "./CallingScreen";
import { useLanguage } from "./i18n";
import "./incoming-call.css";
import "./android-call.css";
import { CallIcon } from "./CallIcon";
import { CallPanel } from "./CallPanel";
import type { CallTool } from "./CallBar";
export function IncomingCall({
  hiddenId,
  onHide,
  initialTool,
}: {
  // Id of the call whose screen is minimized (the call bar shows instead).
  hiddenId: string | null;
  onHide: (id: string) => void;
  initialTool?: CallTool;
}) {
  const { rows, available, busy, error, request } = useCalls();
  const { accounts } = useAccounts();
  const { t } = useLanguage();
  const dialog = useRef<HTMLDialogElement>(null),
    answer = useRef<HTMLButtonElement>(null);
  // A ringing call comes first (it may be a second call during a call); then the call you are
  // talking on, not the one on hold.
  const incoming = (c: (typeof rows)[number]) =>
    c.direction === "incoming" && c.state !== "ended";
  const call =
    rows.find((c) => incoming(c) && c.state === "incoming") ??
    rows.find((c) => incoming(c) && !c.held) ??
    rows.find(incoming);
  const waiting = waitingCall(rows);
  useEffect(() => {
    let active = true;
    let unlisten: undefined | (() => void);
    void listen("call-state", (event) => {
      const data = event.payload as { direction?: unknown; state?: unknown };
      if (data?.direction === "incoming" && active) void request("status");
    }).then((fn) => {
      if (active) unlisten = fn;
      else fn();
    });
    return () => {
      active = false;
      unlisten?.();
    };
  }, []);
  useEffect(() => {
    if (!call || hiddenId === call.id) return;
    const node = dialog.current;
    if (node && !node.open) node.showModal();
    if (call.state === "incoming") answer.current?.focus();
  }, [call?.id, call?.state, hiddenId]);
  function close() {
    if (call) onHide(call.id);
    dialog.current?.close();
  }
  if (!call || hiddenId === call.id) return null;
  const account = accounts.find((a) => a.id === call.accountId);
  const ringing = call.state === "incoming";
  return (
    <dialog
      ref={dialog}
      className={`incoming-call-dialog ${ringing ? "" : "incoming-call-dialog--active"}`}
      aria-labelledby="incoming-call-title"
      onCancel={(e) => {
        e.preventDefault();
        if (!ringing) close();
      }}
    >
      <header>
        <span className="incoming-brand">
          <i /> {t(ringing ? "Incoming call" : "Call")}
        </span>
        {call.state !== "ended" && (
          <button type="button" className="incoming-hide" onClick={close}>
            {t("Minimize call")}
          </button>
        )}
      </header>
      {!ringing && (
        <h2 id="incoming-call-title" className="sr-only">
          {t("Current call")}
        </h2>
      )}
      {ringing ? (
        <section className="call-screen" aria-label={t("Incoming call")}>
          <header className="call-screen__hero">
            {waiting && (
              <p className="call-screen__waiting" role="status">
                {t("Call waiting")}: {callName(waiting.current)}{" "}
                {t("is still on the line")}
              </p>
            )}
            <span className="call-screen__avatar is-pulsing" aria-hidden="true">
              {initials(callName(call))}
            </span>
            <h2 id="incoming-call-title" className="call-screen__name">
              {call.caller ?? t("Unknown caller")}
            </h2>
            <p className="call-screen__account">
              {t("Incoming on")} {account?.label ?? call.accountId}
            </p>
            <p className="call-screen__status" role="status">
              {t(available ? callLabel(call.state) : "Call status unavailable")}
            </p>
            {error && (
              <p className="call-screen__alert" role="alert">
                {t(error)}
              </p>
            )}
          </header>
          <div className="call-screen__big-row">
            <BigButton
              label="Decline"
              tone="end"
              disabled={busy || !available}
              onClick={() => void request("reject", { id: call.id })}
            >
              <CallIcon name="hangup" />
            </BigButton>
            <BigButton
              label={
                busy ? "Answering…" : waiting ? "Hold and answer" : "Answer"
              }
              tone="answer"
              buttonRef={answer}
              disabled={busy || !available}
              onClick={() => void request("answer", { id: call.id })}
            >
              <CallIcon name="phone" />
            </BigButton>
          </div>
          {waiting && (
            <button
              type="button"
              className="call-screen__end-and-answer"
              disabled={busy || !available}
              onClick={() =>
                void (async () => {
                  if (await request("hangup", { id: waiting.current.id }))
                    await request("answer", { id: call.id });
                })()
              }
            >
              {t("End current call and answer")}
            </button>
          )}
        </section>
      ) : (
        <CallPanel
          session={call}
          sessions={rows}
          account={account}
          callsAvailable={available}
          callsBusy={busy}
          onRequest={request}
          initialTool={initialTool}
        />
      )}
      {call.state === "ended" ? (
        <button className="incoming-dismiss" onClick={close}>
          {t("Dismiss")}
        </button>
      ) : null}
      {!ringing && error && <p role="alert">{t(error)}</p>}
    </dialog>
  );
}
