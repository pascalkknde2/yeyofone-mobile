// The microphone and speaker used for calls. The choice is kept on this computer and
// sent to the call engine when the app opens. An empty name is the system default.
import { invoke, isTauri } from "@tauri-apps/api/core";

export type AudioDevice = { name: string; input: boolean; output: boolean };
export type AudioChoice = { input: string; output: string };

const KEY = "yeyofone.audioDevices";

export function loadAudioChoice(): AudioChoice {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) ?? "{}") as AudioChoice;
    return {
      input: typeof saved.input === "string" ? saved.input : "",
      output: typeof saved.output === "string" ? saved.output : "",
    };
  } catch {
    return { input: "", output: "" };
  }
}

export function saveAudioChoice(choice: AudioChoice) {
  try {
    localStorage.setItem(KEY, JSON.stringify(choice));
  } catch {
    // The choice just won't survive a restart.
  }
}

export function parseDevices(value: unknown): AudioDevice[] {
  const data = (value as { data?: unknown } | null)?.data;
  if (!Array.isArray(data)) return [];
  return data.filter(
    (d): d is AudioDevice =>
      typeof d?.name === "string" &&
      d.name !== "" &&
      typeof d.input === "boolean" &&
      typeof d.output === "boolean",
  );
}

async function audioCommand(action: string, extra: Partial<AudioChoice> = {}) {
  return invoke("audio_command", {
    request: {
      schemaVersion: 1,
      requestId: crypto.randomUUID(),
      action,
      ...extra,
    },
  });
}

export async function listAudioDevices(): Promise<AudioDevice[]> {
  return isTauri() ? parseDevices(await audioCommand("list")) : [];
}

/** Tells the call engine. It remembers the choice, even before it has started. */
export async function applyAudioChoice(choice: AudioChoice): Promise<boolean> {
  if (!isTauri()) return true;
  try {
    await audioCommand("select", choice);
    return true;
  } catch {
    return false;
  }
}
