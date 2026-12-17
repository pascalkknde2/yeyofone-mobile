import { useCallback, useEffect, useState } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { parseHistory, type HistoryEntry } from "./recentCalls";

const POLL_MS = 3000;

/** The native call history, refreshed every few seconds. Empty outside the desktop app. */
export function useCallHistory() {
  const [rows, setRows] = useState<HistoryEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const refresh = useCallback(async () => {
    if (!isTauri()) {
      setLoading(false);
      return;
    }
    const requestId = crypto.randomUUID();
    try {
      const value = await invoke("call_history_command", {
        request: { schemaVersion: 1, requestId },
      });
      setRows(parseHistory(value, requestId));
      setError(false);
    } catch {
      setError(true);
    } finally {
      setLoading(false);
    }
  }, []);
  useEffect(() => {
    void refresh();
    const timer = setInterval(() => void refresh(), POLL_MS);
    return () => clearInterval(timer);
  }, [refresh]);
  return { rows, loading, error };
}
