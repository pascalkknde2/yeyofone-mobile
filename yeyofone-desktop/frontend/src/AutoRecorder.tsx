import { useEffect, useRef } from "react";
import { useCalls } from "./useCalls";
import { useAiStatus } from "./AiSettings";
import { aiCommand } from "./ai";
import { assistantKey, setAssistant, useAssistantCalls } from "./aiAssistant";

/**
 * With "Record every call for AI notes" on, starts recording each call once it connects.
 * Each call is started only once, so stopping a recording by hand keeps it stopped.
 * Also queues the notes of calls that had the AI assistant on, once they end.
 */
export function AutoRecorder() {
  const { rows, available, request } = useCalls();
  const { status, refresh } = useAiStatus();
  const started = useRef(new Set<string>());
  // Pick up a changed setting without reopening the app.
  useEffect(() => {
    const timer = setInterval(() => void refresh(), 15_000);
    return () => clearInterval(timer);
  }, [refresh]);
  const enabled = status?.settings.autoRecord === true;
  useEffect(() => {
    if (!enabled) return;
    for (const call of rows) {
      if (
        call.state === "connected" &&
        !call.recording &&
        !call.held &&
        !started.current.has(call.id)
      ) {
        started.current.add(call.id);
        void request("record_start", { id: call.id });
      }
    }
  }, [enabled, rows]);
  const assisted = useAssistantCalls();
  useEffect(() => {
    // Wait for the first status, so a call isn't taken for ended before it is listed.
    if (!available) return;
    for (const key of assisted) {
      const call = rows.find((row) => assistantKey(row) === key);
      if (call && call.state !== "ended") continue;
      setAssistant(key, false);
      // Give the history entry and the recording a moment to be written.
      setTimeout(() => {
        aiCommand("process", { id: key }).catch((error) =>
          console.error("Couldn't queue AI notes", error),
        );
      }, 2000);
    }
  }, [assisted, available, rows]);
  return null;
}
