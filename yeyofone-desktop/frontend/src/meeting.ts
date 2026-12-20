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
