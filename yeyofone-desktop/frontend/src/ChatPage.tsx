import { useEffect, useRef, useState } from "react";
import { useLanguage } from "./i18n";
import { useAccounts } from "./useAccounts";
import { contactNameFor, loadContacts, partyKey } from "./contactStore";
import {
  MAX_CHARS,
  conversation,
  conversations,
  peerKey,
  sendableBody,
  type TextStatus,
} from "./chatLog";
import { chatStore, useChat } from "./chatStore";
import "./chatPage.css";

const STATUS: Record<TextStatus, string> = {
  sending: "Sending…",
  sent: "Sent",
  delivered: "Delivered",
  failed: "Not delivered",
  received: "",
};

export function ChatPage({ search }: { search: string }) {
  const { t, language } = useLanguage();
  const { accounts, statuses } = useAccounts();
  const { messages, unread, saveFailed } = useChat();
  const [peer, setPeer] = useState<string | null>(null);
  const [draft, setDraft] = useState("");
  const [extension, setExtension] = useState("");
  const end = useRef<HTMLLIElement>(null);
  const thread = peer ? conversation(messages, peer) : [];

  useEffect(() => {
    chatStore().open(peer);
    return () => chatStore().open(null);
  }, [peer]);
  useEffect(() => {
    end.current?.scrollIntoView({ block: "nearest" });
  }, [peer, thread.length]);

  const usable = accounts.filter((a) => a.enabled);
  const registered = usable.filter((a) =>
    statuses.some((s) => s.accountId === a.id && s.state === "registered"),
  );
  // Reply from the account the conversation is on, while it can still send.
  const last = thread[thread.length - 1]?.accountId;
  const account =
    registered.find((a) => a.id === last) ?? registered[0] ?? usable[0];

  const name = (key: string) => contactNameFor(key) ?? key;
  const query = search.trim().toLowerCase();
  const matches = (key: string) =>
    !query || key.includes(query) || name(key).toLowerCase().includes(query);
  const recent = conversations(messages).filter((m) => matches(m.peer));
  const talked = new Set(messages.map((m) => m.peer));
  // Contacts you haven't written to yet, if their number can be messaged.
  const others = loadContacts()
    .map((c) => peerKey(partyKey(c.number) ?? ""))
    .filter(
      (key, i, all): key is string =>
        !!key && all.indexOf(key) === i && !talked.has(key) && matches(key),
    );

  function start(value: string) {
    const key = peerKey(value);
    if (!key) return;
    setPeer(key);
    setDraft("");
    setExtension("");
  }
  function submit() {
    const body = sendableBody(draft);
    if (!peer || !account || !body) return;
    chatStore().send(account.id, peer, body);
    setDraft("");
  }
  const time = (at: number) =>
    new Date(at).toLocaleString(language, {
      dateStyle: "short",
      timeStyle: "short",
    });
  const row = (key: string, preview: string) => (
    <li key={key}>
      <button
        type="button"
        aria-current={peer === key ? "true" : undefined}
        onClick={() => start(key)}
      >
        <strong>{name(key)}</strong>
        {unread[key] ? (
          <span className="chat-unread" aria-label={t("Unread")}>
            {unread[key]}
          </span>
        ) : null}
        <small>{preview}</small>
      </button>
    </li>
  );

  return (
    <section className="chat-page">
      <div className="chat-list">
        <h1>{t("Chat")}</h1>
        <form
          onSubmit={(event) => {
            event.preventDefault();
            start(extension);
          }}
        >
          <input
            value={extension}
            aria-label={t("Extension to message")}
            placeholder={t("Extension to message")}
            onChange={(e) => setExtension(e.target.value)}
          />
          <button type="submit" disabled={!peerKey(extension)}>
            {t("Open")}
          </button>
        </form>
        <ul>
          {recent.map((m) => row(m.peer, m.body))}
          {others.map((key) => row(key, key))}
        </ul>
      </div>
      <div className="chat-thread">
        {!peer ? (
          <p className="ws-note">
            {t(
              "Choose a conversation, or enter an extension. Messages are kept on this computer only.",
            )}
          </p>
        ) : (
          <>
            <h2>
              {name(peer)}
              {name(peer) !== peer && <small>{peer}</small>}
            </h2>
            {saveFailed && (
              <p role="alert" className="ws-alert">
                {t("Your messages could not be saved on this computer.")}
              </p>
            )}
            <ul className="chat-messages" aria-live="polite">
              {thread.map((m) => (
                <li key={m.id} className={m.outgoing ? "chat-out" : "chat-in"}>
                  <p>{m.body}</p>
                  <small>
                    {time(m.at)}
                    {STATUS[m.status] && ` · ${t(STATUS[m.status])}`}
                  </small>
                  {m.status === "failed" && (
                    <span className="chat-actions">
                      <button
                        type="button"
                        disabled={!account}
                        onClick={() =>
                          account && chatStore().retry(m.id, account.id)
                        }
                      >
                        {t("Retry")}
                      </button>
                      <button
                        type="button"
                        onClick={() => chatStore().remove(m.id)}
                      >
                        {t("Delete")}
                      </button>
                    </span>
                  )}
                </li>
              ))}
              <li ref={end} aria-hidden="true" />
            </ul>
            {!account && (
              <p className="ws-note">{t("Add and enable an account first.")}</p>
            )}
            <form
              className="chat-compose"
              onSubmit={(event) => {
                event.preventDefault();
                submit();
              }}
            >
              <textarea
                value={draft}
                rows={2}
                maxLength={MAX_CHARS}
                aria-label={t("Message")}
                placeholder={t("Message")}
                onChange={(e) => setDraft(e.target.value)}
                onKeyDown={(e) => {
                  // Enter sends; Shift+Enter is a new line. Not while composing characters.
                  if (
                    e.key === "Enter" &&
                    !e.shiftKey &&
                    !e.nativeEvent.isComposing
                  ) {
                    e.preventDefault();
                    submit();
                  }
                }}
              />
              <button type="submit" disabled={!account || !sendableBody(draft)}>
                {t("Send")}
              </button>
            </form>
          </>
        )}
      </div>
    </section>
  );
}
