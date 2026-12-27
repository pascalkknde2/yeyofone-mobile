import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { CallQualityBadge } from "./CallQualityBadge";
import { CallControlIcon } from "./CallControlIcon";
import { CallIcon } from "./CallIcon";
import "./call-screen.css";
import { useAiStatus } from "./AiSettings";
import { assistantKey, setAssistant, useAssistantCalls } from "./aiAssistant";
import { useLanguage } from "./i18n";
import { callLabel, reasonLabel, callTime } from "./calls";
import { callGroup, callName, initials, otherCall } from "./callGroup";
import { moveInMenu, useCloseOnOutsideClick } from "./menuKeys";
import { useHeldSeconds } from "./holdTimer";
import { useRecentNumbers } from "./recentCalls";
import type { Account } from "./useAccounts";
import type { CallStatus as Call } from "./calls";
import { ConferenceView, type ConferencePerson } from "./ConferenceView";
import { useConferenceState } from "./conferenceStore";
const PAD = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"];
type CallRequest = (
  action: string,
  extra?: Record<string, unknown>,
) => Promise<boolean>;
// "consult" is the Add call form and "attended" the Consult transfer form; both
// start a consultation call.
type Tool = "transfer" | "attended" | "consult" | "keypad";

type Props = {
  session: Call;
  sessions: Call[];
  account: Account | undefined;
  callsAvailable: boolean;
  callsBusy: boolean;
  onRequest: CallRequest;
  // Open with this tool showing (used when the minimized call bar expands).
  initialTool?: Tool;
};

/** How much of a call is protected from someone watching the network, once the audio stream is known. */
function protectionOf(
  call: Call,
  account: Account | undefined,
): { kind: "encrypted" | "setup" | "none"; label: string } | null {
  if (call.mediaEncrypted === null || !account?.transport) return null;
  const tls = account.transport === "tls";
  if (tls && call.mediaEncrypted)
    return { kind: "encrypted", label: "Encrypted" };
  if (tls) return { kind: "setup", label: "Call setup encrypted, audio not" };
  return { kind: "none", label: "Not encrypted" };
}

export function CallPanel({
  session,
  sessions,
  account,
  callsAvailable,
  callsBusy,
  onRequest,
  initialTool,
}: Props) {
  const { t } = useLanguage();
  const [tool, setTool] = useState<Tool | null>(initialTool ?? null);
  const [moreOpen, setMoreOpen] = useState(false);
  const [destination, setDestination] = useState("");
  const [digits, setDigits] = useState("");
  const inputId = useId();
  const moreBox = useRef<HTMLDivElement>(null);
  const moreButton = useRef<HTMLButtonElement>(null);
  useCloseOnOutsideClick(moreOpen, moreBox, () => setMoreOpen(false));

  // An ended call keeps its own summary; otherwise show the live group.
  const live = session.state === "ended" ? null : callGroup(sessions);
  const group = live ?? { kind: "single" as const, call: session };
  const main =
    group.kind === "single"
      ? group.call
      : group.kind === "consult"
        ? group.held
        : group.calls[0];
  // The call you are talking on: the new call during a consultation.
  const talking = group.kind === "consult" ? group.active : main;
  const merged = group.kind === "merged" ? group.calls : null;
  const connected = talking.state === "connected";
  const ended = main.state === "ended";
  // Call waiting: the other call that is connected beside this one (normally on hold).
  const other =
    !ended && group.kind === "single" ? otherCall(sessions, main) : null;
  const disabled = callsBusy || !callsAvailable || main.transferPending;
  const muted = merged ? merged.every((c) => c.muted) : talking.muted;
  // Everyone on a conference sees the same screen: the organiser from its merged calls, the others
  // from the roster the organiser sends.
  const conference = useConferenceState();
  const extensionOf = (call: Call) =>
    call.destination.replace(/[^A-Za-z0-9._+-]/g, "");
  const selfExtension = account?.username ?? "";
  const remoteRoster =
    group.kind === "single" &&
    !ended &&
    conference.remote?.host === extensionOf(main)
      ? conference.remote
      : null;
  const conferencePeople: ConferencePerson[] | null = merged
    ? [
        {
          ext: selfExtension,
          name: account?.label ?? selfExtension,
          self: true,
          calling: false,
        },
        ...merged.map((call) => ({
          ext: extensionOf(call),
          name: callName(call),
          self: false,
          calling: false,
          onEnd: () => void onRequest("hangup", { id: call.id }),
        })),
      ]
    : remoteRoster
      ? [
          {
            ext: selfExtension,
            name: account?.label ?? selfExtension,
            self: true,
            calling: false,
          },
          ...remoteRoster.members
            .filter((m) => m.ext !== selfExtension)
            .map((m) => ({
              ext: m.ext,
              name: m.name,
              self: false,
              calling: m.calling,
            })),
        ]
      : null;
  const conferenceView = conferencePeople ? (
    <ConferenceView
      people={conferencePeople}
      speaking={
        remoteRoster ? new Set(remoteRoster.speaking) : conference.speaking
      }
      muted={muted}
      elapsed={callTime(
        Math.max(...(merged ?? [main]).map((c) => c.durationSeconds)),
      )}
    />
  ) : null;

  function toggle(next: Tool) {
    setMoreOpen(false);
    setTool((current) => (current === next ? null : next));
  }
  const assistedCalls = useAssistantCalls();
  const assisted = assistedCalls.has(assistantKey(main));
  const { status: ai } = useAiStatus();
  const aiReady =
    !!ai?.hasKey &&
    ai.transcriptionAvailable &&
    ai.models.some((m) => m.id === ai.settings.whisperModel && m.installed);
  async function toggleAssistant() {
    setMoreOpen(false);
    const key = assistantKey(main);
    if (assisted) return setAssistant(key, false);
    if (main.recording || (await onRequest("record_start", { id: main.id })))
      setAssistant(key, true);
  }
  async function submitDestination(consult = tool !== "transfer") {
    if (disabled || !connected || !destination.trim()) return;
    const ok = await onRequest(consult ? "consult_start" : "transfer", {
      id: main.id,
      destination: destination.trim(),
      ...(consult ? { consultId: crypto.randomUUID() } : {}),
    });
    if (ok) {
      setTool(null);
      setDestination("");
    }
  }
  async function sendDigit(digit: string) {
    if (await onRequest("dtmf", { id: talking.id, digits: digit }))
      setDigits((current) => (current + digit).slice(-32));
  }
  // The number being dialled for a transfer or an added call. It is filled from
  // the keypad on screen, the keyboard or a paste, not from a text field.
  const dialling = !ended && tool !== null && tool !== "keypad";
  const addToDestination = (text: string) =>
    setDestination((current) => (current + text).slice(0, 512));
  const eraseDigit = () => setDestination((current) => current.slice(0, -1));
  const focusNumber = useRef((node: HTMLOutputElement | null) =>
    node?.focus(),
  ).current;
  // Keyboard shortcuts while the call screen is open: M mute, H hold,
  // K keypad, and digits / * / # send keypad tones. While a number is being
  // dialled, the keys fill it in instead.
  const onKey = useRef<(e: KeyboardEvent) => void>(() => {});
  onKey.current = (e) => {
    if (ended || e.metaKey || e.ctrlKey || e.altKey) return;
    if (
      (e.target as HTMLElement)?.closest?.(
        "input, textarea, select, [role='menu']",
      )
    )
      return;
    if (dialling) {
      if (/^[0-9*#+]$/.test(e.key)) addToDestination(e.key);
      else if (e.key === "Backspace") eraseDigit();
      else if (e.key === "Escape") setTool(null);
      else if (
        e.key === "Enter" &&
        !(e.target as HTMLElement)?.closest?.("button")
      )
        void submitDestination();
      else return;
      e.preventDefault();
      return;
    }
    if (e.repeat) return;
    const key = e.key.toLowerCase();
    const canTalk = !disabled && connected && !talking.held;
    if (key === "m" && !disabled && connected) {
      e.preventDefault();
      void forEachCall("mute", { muted: !muted });
    } else if (
      key === "h" &&
      !disabled &&
      group.kind === "single" &&
      main.state === "connected"
    ) {
      e.preventDefault();
      void onRequest(main.held ? "resume" : "hold", { id: main.id });
    } else if (key === "k" && canTalk) {
      e.preventDefault();
      toggle("keypad");
    } else if (/^[0-9*#]$/.test(e.key) && canTalk) {
      e.preventDefault();
      void sendDigit(e.key);
    }
  };
  useEffect(() => {
    const handler = (e: KeyboardEvent) => onKey.current(e);
    window.addEventListener("keydown", handler);
    return () => window.removeEventListener("keydown", handler);
  }, []);
  const onPaste = useRef<(e: ClipboardEvent) => void>(() => {});
  onPaste.current = (e) => {
    if (!dialling) return;
    const text = e.clipboardData?.getData("text").trim();
    if (!text) return;
    e.preventDefault();
    addToDestination(text);
  };
  useEffect(() => {
    const handler = (e: ClipboardEvent) => onPaste.current(e);
    window.addEventListener("paste", handler);
    return () => window.removeEventListener("paste", handler);
  }, []);
  async function forEachCall(
    action: string,
    extra: Record<string, unknown> = {},
  ) {
    for (const call of merged ?? [talking])
      await onRequest(action, { id: call.id, ...extra });
  }
  const heldFor = useHeldSeconds(sessions);
  const recent = useRecentNumbers();
  const [copied, setCopied] = useState(false);
  async function copyNumber() {
    const text = main.destination;
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      // Older WebViews: fall back to a temporary text field.
      const field = document.createElement("textarea");
      field.value = text;
      document.body.append(field);
      field.select();
      document.execCommand("copy");
      field.remove();
    }
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1500);
  }
  const status = (call: Call) => {
    if (!callsAvailable) return t("Call status unavailable");
    if (call.state === "connected" && call.held) {
      const seconds = heldFor(call);
      return seconds === null
        ? t("On hold")
        : `${t("On hold")} · ${callTime(seconds)}`;
    }
    return call.state === "connected"
      ? callTime(call.durationSeconds)
      : t(callLabel(call.state));
  };

  return (
    <section
      className="call-screen"
      aria-label={t("Current call")}
      aria-live="polite"
    >
      {conferenceView ??
        (group.kind === "single" ? (
          <header className="call-screen__hero">
            <span className="call-screen__avatar" aria-hidden="true">
              {initials(callName(main))}
            </span>
            <div className="call-screen__name-row">
              <h3 className="call-screen__name">{callName(main)}</h3>
              <button
                type="button"
                className="call-screen__copy"
                aria-label={t(copied ? "Copied" : "Copy number")}
                title={t(copied ? "Copied" : "Copy number")}
                onClick={() => void copyNumber()}
              >
                {copied ? <CheckIcon /> : <CopyIcon />}
              </button>
            </div>
            {main.caller && main.caller !== main.destination && (
              <p className="call-screen__number">{main.destination}</p>
            )}
            <p className="call-screen__account">
              {account?.label ?? main.accountId}
            </p>
            {protectionOf(main, account) && (
              <p
                className={`call-screen__protection call-screen__protection--${protectionOf(main, account)!.kind}`}
              >
                {t(protectionOf(main, account)!.label)}
              </p>
            )}
            <p className="call-screen__status" role="status">
              {status(main)}
              {muted && (
                <span className="call-screen__muted">{t("Muted")}</span>
              )}
              {main.recording && (
                <span className="call-screen__rec">● {t("Recording")}</span>
              )}
              {assisted && !ended && (
                <span className="call-screen__ai">{t("AI notes on")}</span>
              )}
            </p>
            {main.reason && (
              <p className="call-screen__note">
                {t(reasonLabel(main.reason))}
                {main.sipCode != null && ended && ` · SIP ${main.sipCode}`}
              </p>
            )}
          </header>
        ) : (
          <header className="call-screen__people">
            <h3 className="call-screen__title">
              {group.kind === "merged"
                ? `${t("Conference")} · ${t("2 people")}`
                : t("2 calls")}
              {group.kind === "merged" && (
                <span>
                  {callTime(
                    Math.max(...group.calls.map((c) => c.durationSeconds)),
                  )}
                </span>
              )}
            </h3>
            <ul>
              {(group.kind === "merged"
                ? group.calls
                : [group.held, group.active]
              ).map((call) => (
                <li key={call.id} className={call.held ? "is-held" : ""}>
                  <span className="call-screen__avatar" aria-hidden="true">
                    {initials(callName(call))}
                  </span>
                  <span className="call-screen__who">
                    <strong>{callName(call)}</strong>
                    <small role="status">{status(call)}</small>
                  </span>
                  {group.kind === "merged" ? (
                    <button
                      type="button"
                      className="call-screen__end-one"
                      disabled={callsBusy || !callsAvailable}
                      onClick={() => void onRequest("hangup", { id: call.id })}
                    >
                      {t("End")}
                    </button>
                  ) : (
                    call === group.active && (
                      <button
                        type="button"
                        className="call-screen__end-one"
                        disabled={disabled || call.state === "ending"}
                        onClick={() =>
                          void onRequest("consult_cancel", {
                            id: group.held.id,
                            consultId: call.id,
                          })
                        }
                      >
                        {t("End")}
                      </button>
                    )
                  )}
                </li>
              ))}
            </ul>
            {group.kind === "consult" && (
              <button
                type="button"
                className="call-screen__merge"
                disabled={disabled || group.active.state !== "connected"}
                onClick={() =>
                  void onRequest("consult_complete", {
                    id: group.held.id,
                    consultId: group.active.id,
                  })
                }
              >
                <CallControlIcon name="complete" />
                {t("Complete transfer")}
              </button>
            )}
            {group.kind === "consult" && (
              <button
                type="button"
                className="call-screen__merge call-screen__merge--secondary"
                disabled={disabled || group.active.state !== "connected"}
                onClick={() =>
                  void onRequest("consult_merge", {
                    id: group.held.id,
                    consultId: group.active.id,
                  })
                }
              >
                <CallControlIcon name="consult" />
                {t("Merge calls")}
              </button>
            )}
          </header>
        ))}

      <CallQualityBadge
        ids={(merged ?? [talking])
          .filter((c) => c.state === "connected" && !c.held)
          .map((c) => c.id)}
      />

      {other && (
        <section className="call-screen__other" aria-label={t("Other call")}>
          <span className="call-screen__avatar" aria-hidden="true">
            {initials(callName(other))}
          </span>
          <span className="call-screen__who">
            <strong>{callName(other)}</strong>
            <small role="status">{status(other)}</small>
          </span>
          {other.held && (
            <button
              type="button"
              className="call-screen__swap"
              disabled={disabled}
              onClick={() => void onRequest("swap", { id: other.id })}
            >
              {t("Swap")}
            </button>
          )}
          <button
            type="button"
            className="call-screen__end-one"
            disabled={disabled}
            onClick={() => void onRequest("hangup", { id: other.id })}
          >
            {t("End")}
          </button>
        </section>
      )}

      {talking.audioError && (
        <p className="call-screen__alert" role="alert">
          {t("Audio unavailable. Check your microphone and speaker.")}
        </p>
      )}
      {connected &&
        !talking.held &&
        !talking.audioActive &&
        !talking.audioError && (
          <p className="call-screen__note">{t("Audio is connecting…")}</p>
        )}
      {main.transferPending && <p role="status">{t("Transferring…")}</p>}
      {!main.transferPending && main.transferCode >= 300 && (
        <p className="call-screen__alert" role="alert">
          {t("Transfer failed. You can retry or resume the call.")} (SIP{" "}
          {main.transferCode})
        </p>
      )}

      {!ended &&
        tool !== null &&
        tool !== "keypad" &&
        group.kind === "single" && (
          <form
            className="call-screen__tool"
            onSubmit={(e) => {
              e.preventDefault();
              void submitDestination();
            }}
          >
            <label htmlFor={inputId} className="call-screen__tool-title">
              {t(
                tool === "consult"
                  ? "Add call"
                  : tool === "attended"
                    ? "Consult transfer"
                    : "Transfer",
              )}
            </label>
            <div className="call-screen__number-row">
              <output
                id={inputId}
                ref={focusNumber}
                tabIndex={0}
                className={`call-screen__dialled${destination ? "" : " is-empty"}`}
              >
                {destination || t("Extension or SIP address")}
              </output>
              <button
                type="button"
                className="call-screen__icon"
                aria-label={t("Erase")}
                title={t("Erase")}
                disabled={!destination}
                onClick={eraseDigit}
              >
                <CallIcon name="erase" />
              </button>
              <button
                type="button"
                className="call-screen__icon"
                aria-label={t("Close")}
                title={t("Close")}
                onClick={() => setTool(null)}
              >
                <CallIcon name="close" />
              </button>
            </div>
            {recent.length > 0 && (
              <div className="call-screen__recent">
                {recent.slice(0, 4).map((number) => (
                  <button
                    key={number}
                    type="button"
                    disabled={disabled}
                    onClick={() => setDestination(number)}
                  >
                    {number}
                  </button>
                ))}
              </div>
            )}
            <div className="call-screen__keypad">
              {PAD.map((digit) => (
                <button
                  key={digit}
                  type="button"
                  disabled={disabled}
                  onClick={() => addToDestination(digit)}
                >
                  {digit}
                </button>
              ))}
            </div>
            <div className="call-screen__destination">
              <button
                type="submit"
                disabled={disabled || !destination.trim() || !connected}
              >
                {t(tool === "transfer" ? "Transfer" : "Call")}
              </button>
              {tool === "transfer" && (
                <button
                  type="button"
                  disabled={disabled || !destination.trim() || !connected}
                  onClick={() => void submitDestination(true)}
                >
                  {t("Consult first")}
                </button>
              )}
            </div>
            {tool !== "transfer" && (
              <small>
                {t("The current call waits on hold while you call.")}
              </small>
            )}
          </form>
        )}

      {!ended && tool === "keypad" && (
        <section className="call-screen__tool" aria-label={t("Keypad")}>
          <output className="call-screen__digits" aria-label={t("Sent digits")}>
            {digits || " "}
          </output>
          <div className="call-screen__keypad">
            {PAD.map((digit) => (
              <button
                key={digit}
                type="button"
                disabled={disabled || !connected || talking.held}
                onClick={() => void sendDigit(digit)}
              >
                {digit}
              </button>
            ))}
          </div>
        </section>
      )}

      {!ended && (
        <div
          className="call-screen__controls"
          role="group"
          aria-label={t("Call controls")}
        >
          <Control
            label={muted ? "Unmute" : "Mute"}
            shortcut="M"
            pressed={muted}
            disabled={disabled || !connected}
            onClick={() => void forEachCall("mute", { muted: !muted })}
          >
            <CallIcon name="mic" off={muted} />
          </Control>
          <Control
            label="Keypad"
            shortcut="K"
            pressed={tool === "keypad"}
            disabled={disabled || !connected || talking.held}
            onClick={() => toggle("keypad")}
          >
            <CallIcon name="keypad" />
          </Control>
          <Control
            label={main.held && group.kind === "single" ? "Resume" : "Hold"}
            shortcut="H"
            pressed={main.held && group.kind === "single"}
            disabled={
              disabled || group.kind !== "single" || main.state !== "connected"
            }
            onClick={() =>
              void onRequest(main.held ? "resume" : "hold", { id: main.id })
            }
          >
            <CallControlIcon name={main.held ? "resume" : "hold"} />
          </Control>
          <Control
            label="Add call"
            pressed={tool === "consult"}
            disabled={
              disabled || group.kind !== "single" || !connected || main.held
            }
            onClick={() => toggle("consult")}
          >
            <AddCallIcon />
          </Control>
          {group.kind === "single" && (
            <Control
              label="Transfer"
              pressed={tool === "transfer"}
              disabled={disabled || !connected || !!other}
              onClick={() => toggle("transfer")}
            >
              <CallControlIcon name="transfer" />
            </Control>
          )}
          <div className="call-screen__more" ref={moreBox}>
            <Control
              label="More"
              pressed={moreOpen}
              buttonRef={moreButton}
              disabled={callsBusy || !callsAvailable || group.kind !== "single"}
              popup
              onClick={() => setMoreOpen(!moreOpen)}
            >
              <MoreIcon />
            </Control>
            {moreOpen && (
              <div
                className="call-screen__menu"
                role="menu"
                aria-label={t("More")}
                onKeyDown={(e) => {
                  if (e.key === "Escape") {
                    e.preventDefault();
                    e.stopPropagation();
                    setMoreOpen(false);
                    moreButton.current?.focus();
                  } else moveInMenu(e, () => setMoreOpen(false));
                }}
              >
                {group.kind === "single" && (
                  <button
                    role="menuitem"
                    autoFocus
                    disabled={disabled || !connected || !!other}
                    onClick={() => toggle("attended")}
                  >
                    <CallControlIcon name="consult" />
                    {t("Consult transfer")}
                  </button>
                )}
                {group.kind === "single" && (
                  <button
                    role="menuitem"
                    disabled={
                      !assisted &&
                      (!aiReady ||
                        disabled ||
                        !connected ||
                        (!main.recording && main.held))
                    }
                    onClick={() => void toggleAssistant()}
                  >
                    <SparklesIcon />
                    <span>
                      {t(assisted ? "Stop AI assistant" : "AI assistant")}
                      <small>
                        {t(
                          assisted
                            ? "Notes will be ready when the call ends"
                            : ai && !aiReady
                              ? "Set it up in Settings › AI assistant"
                              : "Transcript, summary and follow-ups after the call",
                        )}
                      </small>
                    </span>
                  </button>
                )}
                {group.kind === "single" && (
                  <button
                    role="menuitem"
                    disabled={
                      disabled || !connected || (!main.recording && main.held)
                    }
                    onClick={() => {
                      setMoreOpen(false);
                      void onRequest(
                        main.recording ? "record_stop" : "record_start",
                        { id: main.id },
                      );
                    }}
                  >
                    <span className="call-screen__rec-dot" aria-hidden="true" />
                    {t(main.recording ? "Stop recording" : "Start recording")}
                  </button>
                )}
              </div>
            )}
          </div>
          <Control
            label={
              merged
                ? "Hang up all"
                : group.kind === "consult"
                  ? "End added call"
                  : connected
                    ? "Hang up"
                    : "Cancel call"
            }
            tone="end"
            disabled={
              callsBusy || !callsAvailable || talking.state === "ending"
            }
            onClick={() =>
              void (group.kind === "consult"
                ? onRequest("consult_cancel", {
                    id: group.held.id,
                    consultId: group.active.id,
                  })
                : forEachCall("hangup"))
            }
          >
            <CallIcon name="hangup" />
          </Control>
        </div>
      )}
    </section>
  );
}

function Control({
  label,
  tone,
  pressed,
  disabled,
  popup,
  shortcut,
  buttonRef,
  onClick,
  children,
}: {
  label: string;
  tone?: "end";
  pressed?: boolean;
  disabled?: boolean;
  popup?: boolean;
  // Keyboard shortcut, shown in the tooltip.
  shortcut?: string;
  buttonRef?: React.Ref<HTMLButtonElement>;
  onClick: () => void;
  children: ReactNode;
}) {
  const { t } = useLanguage();
  return (
    <button
      type="button"
      ref={buttonRef}
      className={`call-screen__control${tone ? ` call-screen__control--${tone}` : ""}`}
      title={shortcut ? `${t(label)} (${shortcut})` : t(label)}
      aria-keyshortcuts={shortcut}
      aria-pressed={popup ? undefined : pressed}
      aria-haspopup={popup ? "menu" : undefined}
      aria-expanded={popup ? pressed : undefined}
      disabled={disabled}
      onClick={onClick}
    >
      <span className="call-screen__control-icon">{children}</span>
      <span className="call-screen__control-label">{t(label)}</span>
    </button>
  );
}

// Icon paths from Lucide (https://lucide.dev, ISC License); see LICENSES-THIRD-PARTY.md.
function AddCallIcon() {
  return (
    <svg
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z" />
      <path d="M19 2v6" />
      <path d="M16 5h6" />
    </svg>
  );
}
function SparklesIcon() {
  return (
    <svg
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z" />
      <path d="M19 15v6M16 18h6" />
    </svg>
  );
}
function MoreIcon() {
  return (
    <svg
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <circle cx="12" cy="12" r="1" />
      <circle cx="19" cy="12" r="1" />
      <circle cx="5" cy="12" r="1" />
    </svg>
  );
}
function CopyIcon() {
  return (
    <svg
      viewBox="0 0 24 24"
      width="16"
      height="16"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <rect width="14" height="14" x="8" y="8" rx="2" ry="2" />
      <path d="M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2" />
    </svg>
  );
}
function CheckIcon() {
  return (
    <svg
      viewBox="0 0 24 24"
      width="16"
      height="16"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M20 6 9 17l-5-5" />
    </svg>
  );
}
