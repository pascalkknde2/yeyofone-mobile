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

const COLORS = [
  "#567a9d",
  "#6b709d",
  "#946e78",
  "#5a847e",
  "#8d8064",
  "#697d9a",
];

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

// ---- Setting up, scheduling and inviting -------------------------------------------------

/** What an invitation link starts with. The room name follows it. */
export const LINK_PREFIX = "yeyofone://meeting/";

let linkPage = "";

/** The meeting page on the user's PBX, from the add-on address (…/api.php), or "" when it is not usable. */
export function meetingPageFrom(addOnUrl: string): string {
  try {
    const url = new URL(addOnUrl);
    if (url.protocol !== "https:" || !url.pathname.endsWith("/api.php"))
      return "";
    return `${url.origin}${url.pathname.slice(0, -"api.php".length)}meet.php`;
  } catch {
    return "";
  }
}

/** Tells the links where the PBX's meeting page is. Without it a link is the yeyofone:// form. */
export function setMeetingPage(addOnUrl: string) {
  linkPage = meetingPageFrom(addOnUrl);
}

let loading: Promise<void> | null = null;

/** Reads the PBX address once, so invitation links can be a tappable web address. */
export function loadMeetingPage(): Promise<void> {
  loading ??= pbxCommand("status")
    .then((value) => {
      const url = (value as { url?: unknown } | null)?.url;
      if (typeof url === "string") setMeetingPage(url);
    })
    .catch(() => {
      loading = null;
    });
  return loading;
}

/** The link that takes a person into a room: a web page on the PBX that opens the app, or yeyofone:// if none is known. */
export const meetingLink = (room: string) => {
  const name = room.trim().toLowerCase();
  return linkPage
    ? `${linkPage}?room=${encodeURIComponent(name)}`
    : LINK_PREFIX + encodeURIComponent(name);
};

/** The room in a pasted link or typed name, or null when it is not a usable room. */
export function roomFromLink(text: string): string | null {
  const trimmed = text.trim();
  let room = trimmed;
  if (trimmed.toLowerCase().startsWith(LINK_PREFIX)) {
    try {
      room = decodeURIComponent(
        trimmed.slice(LINK_PREFIX.length).split(/[?#]/)[0],
      );
    } catch {
      return null;
    }
  } else if (/^https:\/\//i.test(trimmed)) {
    // The page link on a PBX: https://<pbx>/app/yeyofone/meet.php?room=…
    try {
      const url = new URL(trimmed);
      if (!url.pathname.endsWith("/meet.php")) return null;
      room = url.searchParams.get("room") ?? "";
    } catch {
      return null;
    }
  }
  room = room.trim().toLowerCase();
  return validRoom(room) ? room : null;
}

/** A fresh room name for a meeting: the title's letters and digits, then four random characters. */
export function newRoom(title: string, random: () => number = Math.random) {
  const slug =
    title
      .toLowerCase()
      .replace(/[^\p{L}\p{N}]+/gu, "-")
      .replace(/^-+|-+$/g, "")
      .slice(0, 30)
      .replace(/-+$/g, "") || "meeting";
  const chars = "abcdefghijkmnpqrstuvwxyz23456789";
  let tail = "";
  for (let i = 0; i < 4; i++)
    tail += chars[Math.floor(random() * chars.length)];
  return `${slug}-${tail}`;
}

/** A plain email address, the same rule the app sends to the PBX. */
export const validEmail = (email: string) =>
  email.length <= 80 &&
  /^[^\s@,;<>()\\"]+@[^\s@,;<>()\\"]+\.[^\s@,;<>()\\".][^\s@,;<>()\\"]*$/.test(
    email,
  ) &&
  !email.endsWith(".");

export type Colleague = { extension: string; name: string };

export type ScheduledMeeting = {
  id: string;
  title: string;
  room: string;
  /** Unix seconds, or 0 for a meeting that started right away. */
  start: number;
  created: number;
  invited: string[];
  guests: string[];
  host: string;
  hostExtension: string;
  mine: boolean;
};

const text = (v: unknown, max: number) =>
  typeof v === "string" ? Array.from(v).slice(0, max).join("") : "";
const strings = (v: unknown, max: number, each: number) =>
  Array.isArray(v)
    ? v
        .filter((x): x is string => typeof x === "string" && x.length <= each)
        .slice(0, max)
    : [];

/** The colleagues the PBX listed; anything malformed is dropped. */
export function parseColleagues(v: unknown): Colleague[] {
  if (!Array.isArray(v)) return [];
  const out: Colleague[] = [];
  for (const item of v.slice(0, 300)) {
    const row = item as Partial<Colleague> | null;
    const extension = text(row?.extension, 32);
    if (!/^[0-9A-Za-z*#+._-]{1,32}$/.test(extension)) continue;
    out.push({ extension, name: baseName(text(row?.name, 60)) });
  }
  return out;
}

/** The scheduled meetings the PBX listed; anything malformed is dropped. */
export function parseMeetings(v: unknown): ScheduledMeeting[] {
  if (!Array.isArray(v)) return [];
  const out: ScheduledMeeting[] = [];
  for (const item of v.slice(0, 300)) {
    const m = item as Record<string, unknown> | null;
    const id = text(m?.id, 16);
    const room = text(m?.room, 40);
    if (!/^[0-9a-f]{16}$/.test(id) || !validRoom(room)) continue;
    out.push({
      id,
      title: text(m?.title, 60) || room,
      room,
      start: Number.isFinite(m?.start) ? Math.max(0, Number(m?.start)) : 0,
      created: Number.isFinite(m?.created) ? Number(m?.created) : 0,
      invited: strings(m?.invited, 30, 32),
      guests: strings(m?.guests, 20, 80),
      host: baseName(text(m?.host, 60)),
      hostExtension: text(m?.hostExtension, 32),
      mine: m?.mine === true,
    });
  }
  return out;
}

/** An instant meeting stays "live" in the list for this long after it was made. */
const LIVE_SECONDS = 3 * 3600;
/** A scheduled meeting stays in the list for this long after its start time. */
const LATE_SECONDS = 3600;

/** Meetings worth showing now, soonest first: live ones, then those that start later. */
export function upcoming(list: ScheduledMeeting[], nowSeconds: number) {
  const live = (m: ScheduledMeeting) =>
    m.start === 0 && nowSeconds - m.created < LIVE_SECONDS;
  const later = (m: ScheduledMeeting) =>
    m.start > 0 && m.start > nowSeconds - LATE_SECONDS;
  return list
    .filter((m) => live(m) || later(m))
    .sort((a, b) => (a.start || a.created) - (b.start || b.created));
}

/** Unix seconds for a value from a date-and-time input ("2026-12-22T15:30"), or null if it is not one. */
export function startEpoch(value: string): number | null {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value)) return null;
  const ms = new Date(value).getTime();
  return Number.isFinite(ms) ? Math.floor(ms / 1000) : null;
}

/** The value for a date-and-time input: the next full hour after `now`. */
export function nextHour(now: Date) {
  const at = new Date(now);
  at.setMinutes(0, 0, 0);
  at.setHours(at.getHours() + 1);
  const two = (n: number) => String(n).padStart(2, "0");
  return `${at.getFullYear()}-${two(at.getMonth() + 1)}-${two(at.getDate())}T${two(at.getHours())}:${two(at.getMinutes())}`;
}

/** "Mon 22 Dec, 15:30" for a start time in this person's language. */
export function whenText(start: number, locale?: string) {
  return new Intl.DateTimeFormat(locale, {
    weekday: "short",
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  }).format(new Date(start * 1000));
}

/** The message to paste into an email or chat to invite people. */
export function invitationText(
  meeting: { title: string; room: string; start: number },
  host: string,
  when: string,
) {
  const lines = [
    `${host ? host + " invites you to" : "You are invited to"}: ${meeting.title}`,
  ];
  if (meeting.start > 0) lines.push(when);
  lines.push("", `Join with YeyoFone: ${meetingLink(meeting.room)}`);
  lines.push(`Or open Video meeting and type the room: ${meeting.room}`);
  return lines.join("\n");
}
