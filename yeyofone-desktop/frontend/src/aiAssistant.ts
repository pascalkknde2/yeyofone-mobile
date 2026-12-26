// Calls with the AI assistant on: they are recorded, and notes are queued when they end.
import { useSyncExternalStore } from "react";

let calls: ReadonlySet<string> = new Set();
const listeners = new Set<() => void>();

/** The call-history id of a session, which is what AI notes are stored under. */
export const assistantKey = (call: { id: string; startedAtMs: number }) =>
  `${call.id}:${call.startedAtMs}`;

export const assistantCalls = () => calls;

export function setAssistant(key: string, on: boolean) {
  if (calls.has(key) === on) return;
  const next = new Set(calls);
  if (on) next.add(key);
  else next.delete(key);
  calls = next;
  listeners.forEach((listener) => listener());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

export const useAssistantCalls = () =>
  useSyncExternalStore(subscribe, assistantCalls);
