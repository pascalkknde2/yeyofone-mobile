import { invoke } from "@tauri-apps/api/core";
import type { Segment } from "./ai";

export type Transcribed = {
  segments: Segment[];
  durationMs: number;
  model: string;
};

const SPEAKERS = ["you", "them", "unknown"] as const;

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}

export function parseTranscribed(v: unknown): Transcribed | null {
  if (!isObject(v) || !Array.isArray(v.segments)) return null;
  const num = (x: unknown) => (typeof x === "number" && x >= 0 ? x : 0);
  return {
    segments: v.segments
      .filter(isObject)
      .filter((s) => typeof s.text === "string" && s.text.length > 0)
      .map((s) => ({
        speaker:
          SPEAKERS.find((x) => x === s.speaker) ??
          ("unknown" as Segment["speaker"]),
        startMs: num(s.startMs),
        endMs: num(s.endMs),
        text: String(s.text),
      })),
    durationMs: num(v.durationMs),
    model: typeof v.model === "string" ? v.model : "",
  };
}

/** The file type of a chosen file, for the converter ("m4a"), or "" when it has none. */
export function extensionOf(name: string): string {
  const match = /\.([A-Za-z0-9]{1,5})$/.exec(name);
  return match ? match[1]!.toLowerCase() : "";
}

/** Speech to text on this computer. `language` is "auto" or a code such as "fr". */
export async function transcribeAudio(
  audio: Uint8Array<ArrayBuffer>,
  extension: string,
  language: string,
): Promise<Transcribed> {
  const reply = await invoke("ai_transcribe", audio, {
    headers: { "x-extension": extension || "wav", "x-language": language },
  });
  const parsed = parseTranscribed(reply);
  if (!parsed) throw "The transcript couldn't be read.";
  return parsed;
}

export type ExportFormat = "srt" | "vtt" | "txt";

/** Saves subtitles or text into the Downloads folder; returns the file's name. */
export async function exportTranscript(
  segments: Segment[],
  format: ExportFormat,
  speakers: boolean,
  name: string,
): Promise<string> {
  const body = new TextEncoder().encode(JSON.stringify({ segments }));
  const reply = await invoke("ai_export", body, {
    headers: {
      "x-format": format,
      "x-speakers": speakers ? "1" : "0",
      // Header values must be plain ASCII; the app cleans the name again.
      "x-name": name.replace(/[^\x20-\x7e]/g, "-").slice(0, 80),
    },
  });
  return isObject(reply) && typeof reply.file === "string"
    ? reply.file
    : "your Downloads folder";
}

/** What was said, as one paragraph, for pasting. */
export function dictationText(segments: Segment[]): string {
  return segments
    .map((s) => s.text.trim())
    .filter(Boolean)
    .join(" ");
}

/** Languages offered for dictation; "auto" lets the speech model decide. */
export const LANGUAGES: [code: string, label: string][] = [
  ["auto", "Detect automatically"],
  ["en", "English"],
  ["fr", "Français"],
  ["es", "Español"],
  ["de", "Deutsch"],
  ["pt", "Português"],
  ["it", "Italiano"],
  ["nl", "Nederlands"],
  ["sw", "Kiswahili"],
  ["ar", "العربية"],
  ["hi", "हिन्दी"],
  ["zh", "中文"],
];
