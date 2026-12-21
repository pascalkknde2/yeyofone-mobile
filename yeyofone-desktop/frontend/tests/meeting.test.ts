import { describe, expect, test } from "bun:test";
import {
  baseName,
  CHAT_MAX,
  chatReceived,
  chatText,
  clipNotes,
  NOTES_MAX,
  notesKey,
  handReceived,
  NAME_MAX,
  nameReceived,
  nameText,
  shownName,
  clock,
  colorOf,
  deviceId,
  initialsOf,
  parsePass,
  validRoom,
} from "../src/meeting";

test("room names follow the PBX rule", () => {
  for (const room of ["sales", " Équipe 2 ", "a-b_c"])
    expect(validRoom(room)).toBe(true);
  for (const room of ["", "  ", "-x", "a/b", "a".repeat(41)])
    expect(validRoom(room)).toBe(false);
});

test("an incomplete pass is refused", () => {
  expect(() => parsePass({ url: "wss://x" })).toThrow();
  expect(parsePass({ url: "wss://x", token: "a.b.c" }).room).toBe("");
});

test("this computer keeps one device id", () => {
  const values = new Map<string, string>();
  const storage = {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => void values.set(key, value),
  };
  expect(deviceId(storage)).toBe(deviceId(storage));
});

test("avatars show initials and keep their colour", () => {
  expect(baseName("Sam · 1005")).toBe("Sam");
  expect(initialsOf("Sarah Ndion · 1005")).toBe("SN");
  expect(initialsOf("meet1005 · 1005")).toBe("ME");
  expect(initialsOf("")).toBe("?");
  expect(colorOf("a/b")).toBe(colorOf("a/b"));
  expect(colorOf("a/b")).toMatch(/^#[0-9a-f]{6}$/);
});

test("the meeting clock", () => {
  expect(clock(0)).toBe("00:00");
  expect(clock(265)).toBe("04:25");
  expect(clock(3723)).toBe("1:02:03");
  expect(clock(-5)).toBe("00:00");
});

describe("chat", () => {
  test("trims, and refuses an empty message", () => {
    expect(chatText("  hello  ")).toBe("hello");
    expect(chatText("   ")).toBeNull();
    expect(chatText("")).toBeNull();
  });
  test("cuts a long message to the limit", () => {
    expect(chatText("a".repeat(CHAT_MAX + 50))?.length).toBe(CHAT_MAX);
    expect(chatText("é".repeat(CHAT_MAX + 1))?.length).toBe(CHAT_MAX);
  });
  test("reads what arrives, and ignores bytes that are not text", () => {
    expect(chatReceived(new TextEncoder().encode(" hi "))).toBe("hi");
    expect(chatReceived(new Uint8Array([0xff, 0xfe, 0xfd]))).toBeNull();
    expect(chatReceived(new Uint8Array())).toBeNull();
  });
});

test("a raised hand is 1 and a lowered one is 0; anything else is ignored", () => {
  expect(handReceived(new Uint8Array([0x31]))).toBe(true);
  expect(handReceived(new Uint8Array([0x30]))).toBe(false);
  expect(handReceived(new Uint8Array([0x32]))).toBeNull();
  expect(handReceived(new Uint8Array([0x31, 0x31]))).toBeNull();
  expect(handReceived(new Uint8Array())).toBeNull();
});

describe("announced names", () => {
  test("trims and cuts to the limit; empty is nothing", () => {
    expect(nameText("  Sarah Ndion · 1005 ")).toBe("Sarah Ndion · 1005");
    expect(nameText("   ")).toBeNull();
    expect(nameText("é".repeat(NAME_MAX + 5))?.length).toBe(NAME_MAX);
  });
  test("reads what arrives, and ignores bytes that are not text", () => {
    expect(nameReceived(new TextEncoder().encode(" Sam "))).toBe("Sam");
    expect(nameReceived(new Uint8Array([0xff, 0xfe]))).toBeNull();
    expect(nameReceived(new Uint8Array())).toBeNull();
  });
  test("prefers the announced name and falls back to the participant's", () => {
    expect(shownName("Sarah Ndion · 1005", "meet1005")).toBe("Sarah Ndion");
    expect(shownName(undefined, "meet1005")).toBe("meet1005");
    expect(shownName("  ", "Sam · 1002")).toBe("Sam");
  });
});

test("notes are kept per room, whatever the capital letters, and are cut to a limit", () => {
  expect(notesKey(" Weekly Sync ")).toBe(notesKey("weekly sync"));
  expect(notesKey("a")).not.toBe(notesKey("b"));
  expect(clipNotes("a".repeat(NOTES_MAX + 10)).length).toBe(NOTES_MAX);
  expect(clipNotes("short")).toBe("short");
});

describe("reactions and recording names", () => {
  test("only the offered reactions are accepted", async () => {
    const { REACTIONS, reactionReceived } = await import("../src/meeting");
    const bytes = (text: string) => new TextEncoder().encode(text);
    for (const emoji of REACTIONS) expect(reactionReceived(bytes(emoji))).toBe(emoji);
    expect(reactionReceived(bytes("hello"))).toBeNull();
    expect(reactionReceived(bytes("👍👍"))).toBeNull();
    expect(reactionReceived(new Uint8Array([0xff, 0xfe]))).toBeNull();
    expect(reactionReceived(new Uint8Array())).toBeNull();
  });
  test("a recording is named after the room and the start time", async () => {
    const { recordingName } = await import("../src/meeting");
    const at = new Date(2026, 11, 20, 15, 4, 5);
    expect(recordingName("Test", at)).toBe("test-20261220-150405");
    expect(recordingName("Weekly sync / team!", at)).toBe("weekly-sync-team-20261220-150405");
    expect(recordingName("../..", at)).toBe("meeting-20261220-150405");
    expect(recordingName("é".repeat(5), at)).toBe("meeting-20261220-150405");
  });
});
