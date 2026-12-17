import { invoke, isTauri } from "@tauri-apps/api/core";

const KEY = "yeyofone.callWaiting";

/** Call waiting is on unless the user turned it off. */
export function loadCallWaiting(): boolean {
  try {
    return localStorage.getItem(KEY) !== "off";
  } catch {
    return true;
  }
}

export function saveCallWaiting(enabled: boolean) {
  try {
    localStorage.setItem(KEY, enabled ? "on" : "off");
  } catch {
    // The choice just won't survive a restart.
  }
}

/** Tells the call engine. It remembers the choice, even before it has started. */
export async function applyCallWaiting(enabled: boolean): Promise<boolean> {
  if (!isTauri()) return true;
  try {
    await invoke("calls_command", {
      request: {
        schemaVersion: 1,
        requestId: crypto.randomUUID(),
        action: "set_call_waiting",
        enabled,
      },
    });
    return true;
  } catch {
    return false;
  }
}
