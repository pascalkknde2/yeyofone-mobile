// The one owner of chat history in the running app: it receives texts whatever page is open,
// sends them, and times out the ones nothing confirms.
import { useEffect, useSyncExternalStore } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import {
  addMessage,
  oldestWaiting,
  parseLog,
  setStatus,
  type ChatMessage,
  type TextStatus,
} from "./chatLog";

export type TextEvent = {
  accountId: string;
  /** 1 a text, 2 a receipt, 3 the PBX's answer (`code`) to a text sent. */
  kind: number;
  code: number;
  user: string;
  body: string;
};

export type ChatState = {
  messages: ChatMessage[];
  unread: Record<string, number>;
  saveFailed: boolean;
};

type Send = (
  action: "text_send" | "text_receipt",
  accountId: string,
  user: string,
  body: string,
) => Promise<void>;

const LOG_KEY = "yeyofone.chat";
const UNREAD_KEY = "yeyofone.chat.unread";
// How long the PBX has to answer a text, and then the other app to confirm it.
const ANSWER_TIMEOUT_MS = 20_000;
const RECEIPT_TIMEOUT_MS = 30_000;

type Storage = Pick<globalThis.Storage, "getItem" | "setItem">;

export function createChatStore(storage: Storage, send: Send) {
  const read = (key: string) => {
    try {
      return storage.getItem(key);
    } catch {
      return null;
    }
  };
  let unread: Record<string, number> = {};
  try {
    unread = JSON.parse(read(UNREAD_KEY) ?? "{}") ?? {};
  } catch {
    // A damaged count only means nothing is marked unread.
  }
  let state: ChatState = {
    messages: parseLog(read(LOG_KEY)),
    unread,
    saveFailed: false,
  };
  let openPeer: string | null = null;
  const listeners = new Set<() => void>();
  const timers = new Map<string, ReturnType<typeof setTimeout>>();

  function commit(next: Partial<ChatState>) {
    state = { ...state, ...next };
    try {
      storage.setItem(LOG_KEY, JSON.stringify(state.messages));
      storage.setItem(UNREAD_KEY, JSON.stringify(state.unread));
      state = { ...state, saveFailed: false };
    } catch {
      state = { ...state, saveFailed: true };
    }
    listeners.forEach((listener) => listener());
  }
  function stopTimer(id: string) {
    clearTimeout(timers.get(id));
    timers.delete(id);
  }
  function fail(id: string, onlyIf?: TextStatus) {
    stopTimer(id);
    commit({ messages: setStatus(state.messages, id, "failed", onlyIf) });
  }
  function startTimer(id: string, ms: number, from: TextStatus) {
    stopTimer(id);
    timers.set(
      id,
      setTimeout(() => fail(id, from), ms),
    );
  }
  function dispatch(message: ChatMessage) {
    startTimer(message.id, ANSWER_TIMEOUT_MS, "sending");
    void send("text_send", message.accountId, message.peer, message.body).catch(
      () => fail(message.id, "sending"),
    );
  }

  return {
    getState: () => state,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    send(accountId: string, peer: string, body: string) {
      const message: ChatMessage = {
        id: crypto.randomUUID(),
        accountId,
        peer,
        body,
        at: Date.now(),
        outgoing: true,
        status: "sending",
      };
      commit({ messages: addMessage(state.messages, message) });
      dispatch(message);
    },
    retry(id: string, accountId: string) {
      const found = state.messages.find((m) => m.id === id);
      if (!found || found.status !== "failed") return;
      const message: ChatMessage = { ...found, accountId, status: "sending" };
      commit({
        messages: state.messages.map((m) => (m.id === id ? message : m)),
      });
      dispatch(message);
    },
    remove(id: string) {
      stopTimer(id);
      commit({ messages: state.messages.filter((m) => m.id !== id) });
    },
    /** The conversation on screen, whose new texts are already read. */
    open(peer: string | null) {
      openPeer = peer;
      if (peer && state.unread[peer]) {
        const { [peer]: _, ...rest } = state.unread;
        commit({ unread: rest });
      }
    },
    receive(event: TextEvent) {
      if (event.kind === 1) {
        const next: Partial<ChatState> = {
          messages: addMessage(state.messages, {
            id: crypto.randomUUID(),
            accountId: event.accountId,
            peer: event.user,
            body: event.body,
            at: Date.now(),
            outgoing: false,
            status: "received",
          }),
        };
        if (openPeer !== event.user)
          next.unread = {
            ...state.unread,
            [event.user]: (state.unread[event.user] ?? 0) + 1,
          };
        commit(next);
        // Tells the sender's app it arrived, once it is safely stored.
        if (!state.saveFailed)
          void send(
            "text_receipt",
            event.accountId,
            event.user,
            event.body,
          ).catch(() => {});
      } else if (event.kind === 2) {
        // The receipt can overtake the PBX's own answer.
        const found =
          oldestWaiting(state.messages, event.user, event.body, "sent") ??
          oldestWaiting(state.messages, event.user, event.body, "sending");
        if (!found) return;
        stopTimer(found.id);
        commit({
          messages: setStatus(state.messages, found.id, "delivered"),
        });
      } else if (event.kind === 3) {
        const found = oldestWaiting(
          state.messages,
          event.user,
          event.body,
          "sending",
        );
        if (!found) return;
        if (event.code < 200 || event.code > 299) return fail(found.id);
        commit({ messages: setStatus(state.messages, found.id, "sent") });
        startTimer(found.id, RECEIPT_TIMEOUT_MS, "sent");
      }
    },
  };
}

async function command(action: string, extra: Record<string, unknown> = {}) {
  const requestId = crypto.randomUUID();
  const wire = await invoke<{ requestId: string; data: unknown }>(
    "conference_command",
    { request: { schemaVersion: 1, requestId, action, ...extra } },
  );
  if (wire.requestId !== requestId) throw new Error("malformed chat response");
  return wire.data;
}

let store: ReturnType<typeof createChatStore> | null = null;

export function chatStore() {
  store ??= createChatStore(
    localStorage,
    async (action, accountId, user, body) => {
      await command(action, { accountId, user, body });
    },
  );
  return store;
}

export function useChat(): ChatState {
  const current = chatStore();
  return useSyncExternalStore(current.subscribe, current.getState);
}

/** Receives texts for as long as the app is open. Call once, from the app's root. */
export function useChatReceiver() {
  useEffect(() => {
    if (!isTauri()) return;
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    async function poll() {
      // The engine hands each event over once, so take them even if this effect has ended.
      const events = await command("text_inbox").catch(() => []);
      if (Array.isArray(events))
        for (const event of events as TextEvent[]) chatStore().receive(event);
      if (active) timer = setTimeout(() => void poll(), 1000);
    }
    void poll();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, []);
}
