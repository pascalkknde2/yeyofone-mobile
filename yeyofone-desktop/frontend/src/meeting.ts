// Video meeting rooms: the pass comes from the PBX add-on, the media goes through LiveKit.
import { pbxCommand } from "./pbx";

export type MeetingPass = { url: string; token: string; room: string };

/** The same rule the PBX applies: starts with a letter or number, up to 40 characters. */
export const validRoom = (room: string) =>
  /^[\p{L}\p{N}][\p{L}\p{N} _-]{0,39}$/u.test(room.trim());

export function parsePass(v: unknown): MeetingPass {
  const pass = v as Partial<MeetingPass> | null;
  if (!pass || typeof pass.url !== "string" || typeof pass.token !== "string")
    throw Error("The PBX sent an invalid meeting pass.");
  return { url: pass.url, token: pass.token, room: String(pass.room ?? "") };
}

const DEVICE_KEY = "yeyofone.meeting.device";

/** A random id that keeps this computer apart from the user's other devices in a room. */
export function deviceId(storage: Pick<Storage, "getItem" | "setItem">) {
  const saved = storage.getItem(DEVICE_KEY);
  if (saved && /^[0-9A-Za-z-]{8,64}$/.test(saved)) return saved;
  const id = crypto.randomUUID();
  storage.setItem(DEVICE_KEY, id);
  return id;
}

export async function requestPass(room: string): Promise<MeetingPass> {
  return parsePass(
    await pbxCommand("meetingToken", {
      room: room.trim(),
      device: deviceId(localStorage),
    }),
  );
}

/** The name without its extension: "Sam · 1005" is shown as "Sam". */
export const baseName = (name: string) => name.split(" · ")[0].trim();

/** Up to two capital letters for an avatar: "Sarah Ndion" is SN, "meet1005" is ME. */
export function initialsOf(name: string) {
  const words = baseName(name).split(/\s+/).filter(Boolean);
  const letters =
    words.length > 1 ? words[0][0] + words[1][0] : (words[0] ?? "").slice(0, 2);
  return letters.toUpperCase() || "?";
}

const COLORS = ["#567a9d", "#6b709d", "#946e78", "#5a847e", "#8d8064", "#697d9a"];

/** The same person always gets the same avatar colour. */
export function colorOf(identity: string) {
  let hash = 0;
  for (const char of identity) hash = (hash * 31 + char.charCodeAt(0)) >>> 0;
  return COLORS[hash % COLORS.length];
}

/** 4:25 for 265 seconds, 1:02:03 after an hour. */
export function clock(seconds: number) {
  const s = Math.max(0, Math.floor(seconds));
  const minutes = Math.floor(s / 60) % 60;
  const hours = Math.floor(s / 3600);
  const two = (n: number) => String(n).padStart(2, "0");
  return hours > 0
    ? `${hours}:${two(minutes)}:${two(s % 60)}`
    : `${two(minutes)}:${two(s % 60)}`;
}

/** The longest chat message, in characters. */
export const CHAT_MAX = 500;

/** A message ready to send: trimmed and cut to the limit, or null when there is nothing to say. */
export function chatText(raw: string): string | null {
  const text = Array.from(raw.trim()).slice(0, CHAT_MAX).join("");
  return text.length > 0 ? text : null;
}

/** What arrived on the chat channel, or null when it is empty or not text. */
export function chatReceived(bytes: Uint8Array): string | null {
  try {
    return chatText(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  } catch {
    return null;
  }
}

/** What arrived on the hand channel: true for a raised hand, false for a lowered one, null for anything else. */
export function handReceived(bytes: Uint8Array): boolean | null {
  if (bytes.length !== 1) return null;
  return bytes[0] === 0x31 ? true : bytes[0] === 0x30 ? false : null;
}

/** The longest announced name, in characters. */
export const NAME_MAX = 60;

/** A name ready to announce: trimmed and cut to the limit, or null when it is empty. */
export function nameText(raw: string): string | null {
  const text = Array.from(raw.trim()).slice(0, NAME_MAX).join("");
  return text.length > 0 ? text : null;
}

/** What arrived on the name channel, or null when it is empty or not text. */
export function nameReceived(bytes: Uint8Array): string | null {
  try {
    return nameText(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  } catch {
    return null;
  }
}

/** The name to show: the announced one, else the participant's own, without its extension. */
export function shownName(announced: string | undefined, own: string) {
  return baseName(announced ?? "") || baseName(own);
}
/** The longest private note, in characters. */
export const NOTES_MAX = 20000;

/** Where a room's private notes are kept: the same name rule the PBX uses for the room. */
export const notesKey = (room: string) =>
  `yeyofone.meeting.notes.${room.trim().toLowerCase()}`;

/** Notes cut to the limit. */
export const clipNotes = (text: string) =>
  Array.from(text).slice(0, NOTES_MAX).join("");

/** The reactions on offer. Only these are shown when received, so nobody can send arbitrary text this way. */
export const REACTIONS = ["👍", "👏", "❤️", "😂", "😮", "🎉"] as const;

/** What arrived on the reaction channel: one of the offered reactions, or null for anything else. */
export function reactionReceived(bytes: Uint8Array): string | null {
  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
    return (REACTIONS as readonly string[]).includes(text) ? text : null;
  } catch {
    return null;
  }
}

/** The file name for a recording of a room started at a moment: room-20261220-153045. */
export function recordingName(room: string, at: Date) {
  const two = (n: number) => String(n).padStart(2, "0");
  const slug =
    room
      .trim()
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, "-")
      .replace(/^-+|-+$/g, "")
      .slice(0, 40) || "meeting";
  return `${slug}-${at.getFullYear()}${two(at.getMonth() + 1)}${two(at.getDate())}-${two(at.getHours())}${two(at.getMinutes())}${two(at.getSeconds())}`;
}
