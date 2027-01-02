"use client";

import { useCallback, useSyncExternalStore } from "react";

export type HistoryEntry = {
  id: string;
  number: string;
  name: string;
  direction: "incoming" | "outgoing";
  startedAt: number;
  /** Seconds talked; 0 when never answered. */
  seconds: number;
  answered: boolean;
};

export type Contact = { id: string; name: string; number: string };

export type ChatMessage = {
  id: string;
  peer: string;
  body: string;
  at: number;
  mine: boolean;
  /** Only for sent messages: delivered once the other app returns a receipt. */
  status?: "sending" | "sent" | "delivered" | "failed";
};

export type Data = {
  history: HistoryEntry[];
  contacts: Contact[];
  messages: ChatMessage[];
  /** When Recents and Message were last looked at, for the unread badges. */
  seenCalls: number;
  seenMessages: number;
};

const EMPTY: Data = { history: [], contacts: [], messages: [], seenCalls: 0, seenMessages: 0 };
const listeners = new Set<() => void>();
const cache = new Map<string, Data>();

const keyFor = (account: string) => `yeyofone:${account}`;

export function readData(account: string): Data {
  let data = cache.get(account);
  if (!data) {
    try {
      data = { ...EMPTY, ...JSON.parse(localStorage.getItem(keyFor(account)) ?? "{}") };
    } catch {
      data = EMPTY;
    }
    cache.set(account, data!);
  }
  return data!;
}

/** Each account keeps its own history, contacts and messages in this browser only. */
export function updateData(account: string, change: (data: Data) => Data) {
  const next = change(readData(account));
  next.history = next.history.slice(0, 200);
  next.messages = next.messages.slice(-500);
  cache.set(account, next);
  try {
    localStorage.setItem(keyFor(account), JSON.stringify(next));
  } catch {
    // Storage full or blocked: keep working from memory.
  }
  listeners.forEach((listener) => listener());
}

export function useData(account: string): Data {
  const subscribe = useCallback((listener: () => void) => {
    listeners.add(listener);
    return () => void listeners.delete(listener);
  }, []);
  return useSyncExternalStore(
    subscribe,
    () => readData(account),
    () => EMPTY,
  );
}

export const nameFor = (data: Data, number: string, fallback = "") =>
  data.contacts.find((c) => c.number === number)?.name || fallback || number;
