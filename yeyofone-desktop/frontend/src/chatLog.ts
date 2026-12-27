// Text chat history and its status rules, the same as the iPhone app's TextChat.swift.
// The PBX answers 202 even when the recipient is offline, so a text only counts as delivered once
// the other app sends a receipt; without one it is shown as not delivered, with a retry.

export type TextStatus =
  | "sending"
  /** The PBX accepted it; not yet confirmed by the other app. */
  | "sent"
  | "delivered"
  | "failed"
  | "received";

export type ChatMessage = {
  id: string;
  /** The other person's extension, in lower case as the engine reports it. */
  peer: string;
  /** The account it was sent from or arrived at. */
  accountId: string;
  body: string;
  at: number;
  outgoing: boolean;
  status: TextStatus;
};

export const MAX_PER_PEER = 500;
export const MAX_CHARS = 2000;
const MAX_BYTES = 4096;

/** An extension the engine can message, or null. */
export function peerKey(value: string): string | null {
  const key = value.trim().toLowerCase();
  return /^[a-z0-9._+-]{1,32}$/.test(key) ? key : null;
}

/** What would be sent for a draft, or null when there is nothing sendable. */
export function sendableBody(draft: string): string | null {
  const body = draft.trim().slice(0, MAX_CHARS);
  if (!body || body.includes("\0")) return null;
  return new TextEncoder().encode(body).length <= MAX_BYTES ? body : null;
}

/** Adds a message, dropping the oldest of that conversation past the limit. */
export function addMessage(
  log: ChatMessage[],
  message: ChatMessage,
): ChatMessage[] {
  const next = [...log, message];
  const same = next.filter((m) => m.peer === message.peer);
  if (same.length <= MAX_PER_PEER) return next;
  const drop = new Set(same.slice(0, same.length - MAX_PER_PEER));
  return next.filter((m) => !drop.has(m));
}

export function setStatus(
  log: ChatMessage[],
  id: string,
  status: TextStatus,
  onlyIf?: TextStatus,
): ChatMessage[] {
  return log.map((m) =>
    m.id === id && (!onlyIf || m.status === onlyIf) ? { ...m, status } : m,
  );
}

/** The oldest sent message still waiting in `status`, which an answer or receipt settles. */
export function oldestWaiting(
  log: ChatMessage[],
  peer: string,
  body: string,
  status: TextStatus,
): ChatMessage | undefined {
  return log.find(
    (m) =>
      m.outgoing && m.status === status && m.peer === peer && m.body === body,
  );
}

export function conversation(log: ChatMessage[], peer: string): ChatMessage[] {
  return log.filter((m) => m.peer === peer);
}

/** The last message of each conversation, newest conversation first. */
export function conversations(log: ChatMessage[]): ChatMessage[] {
  const last = new Map<string, ChatMessage>();
  for (const message of log) last.set(message.peer, message);
  return [...last.values()].sort((a, b) => b.at - a.at);
}

const STATUSES: TextStatus[] = [
  "sending",
  "sent",
  "delivered",
  "failed",
  "received",
];

/** Reads saved history. A send still waiting when the app stopped can't be known to have arrived. */
export function parseLog(raw: string | null): ChatMessage[] {
  try {
    const value: unknown = JSON.parse(raw ?? "[]");
    if (!Array.isArray(value)) return [];
    return value
      .filter(
        (m): m is ChatMessage =>
          !!m &&
          typeof m.id === "string" &&
          typeof m.peer === "string" &&
          typeof m.accountId === "string" &&
          typeof m.body === "string" &&
          typeof m.at === "number" &&
          typeof m.outgoing === "boolean" &&
          STATUSES.includes(m.status),
      )
      .map((m) => (m.status === "sending" ? { ...m, status: "failed" } : m));
  } catch {
    return [];
  }
}
