// What a meeting shares with the other YeyoFone apps: room names, links and the data channels.

export const validRoom = (room: string) => /^[\p{L}\p{N}][\p{L}\p{N} _-]{0,39}$/u.test(room.trim());

/** The room in a typed name or a pasted invitation link, or null when it is neither. */
export function roomFromLink(text: string): string | null {
  let room = text.trim();
  try {
    if (/^yeyofone:\/\/meeting\//i.test(room)) {
      room = decodeURIComponent(room.slice("yeyofone://meeting/".length).split(/[?#]/)[0]);
    } else if (/^https:\/\//i.test(room)) {
      const url = new URL(room);
      if (!url.pathname.endsWith("/meet.php")) return null;
      room = url.searchParams.get("room") ?? "";
    }
  } catch {
    return null;
  }
  room = room.trim().toLowerCase();
  return validRoom(room) ? room : null;
}

/** The meeting page on the phone system; it opens the YeyoFone app on the room. */
export const meetingLink = (domain: string, room: string) =>
  `https://${domain}/app/yeyofone/meet.php?room=${encodeURIComponent(room.trim().toLowerCase())}`;

export const CHAT_MAX = 500;
export const NAME_MAX = 60;

/** Text from another person: trimmed and cut to the limit, or null when empty or not text. */
export function received(bytes: Uint8Array, max: number): string | null {
  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes).trim();
    return Array.from(text).slice(0, max).join("") || null;
  } catch {
    return null;
  }
}

/** "Sam · 1005" is shown as "Sam". */
export const baseName = (name: string) => name.split(" · ")[0].trim();

/** A random id that keeps this browser apart from the person's other devices in a room. */
export function deviceId() {
  const key = "yeyofone:meeting-device";
  let id = localStorage.getItem(key);
  if (!id || !/^[0-9A-Za-z-]{8,64}$/.test(id)) localStorage.setItem(key, (id = crypto.randomUUID()));
  return id;
}
