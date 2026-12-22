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

import {
  invitationText,
  meetingLink,
  newRoom,
  nextHour,
  parseColleagues,
  parseMeetings,
  meetingPageFrom,
  roomFromLink,
  setMeetingPage,
  startEpoch,
  upcoming,
  validEmail,
} from "../src/meeting";

test("a link round-trips to its room, and a plain name works too", () => {
  expect(meetingLink(" Sales Team ")).toBe("yeyofone://meeting/sales%20team");
  expect(roomFromLink(meetingLink("Sales Team"))).toBe("sales team");
  expect(roomFromLink("  Standup-1 ")).toBe("standup-1");
  expect(roomFromLink("yeyofone://meeting/ok?x=1")).toBe("ok");
  for (const bad of ["", "yeyofone://meeting/", "yeyofone://meeting/%E0%A4%A", "a/b", "https://x.test/y"])
    expect(roomFromLink(bad)).toBeNull();
});

test("a new room is valid, readable and different each time", () => {
  const room = newRoom("Weekly sync — Q1!", () => 0.5);
  expect(room).toMatch(/^weekly-sync-q1-[a-z2-9]{4}$/);
  expect(validRoom(room)).toBe(true);
  expect(newRoom("", () => 0)).toMatch(/^meeting-/);
  expect(validRoom(newRoom("é".repeat(80)))).toBe(true);
  expect(newRoom("x", () => 0.1)).not.toBe(newRoom("x", () => 0.9));
});

test("email addresses are checked simply", () => {
  for (const ok of ["a@b.co", "tim.martin+x@mail.example.org"]) expect(validEmail(ok)).toBe(true);
  for (const bad of ["", "a@b", "@b.co", "a b@c.co", "a@b.co,c@d.co", "<a@b.co>", "a@b."])
    expect(validEmail(bad)).toBe(false);
});

test("colleagues and meetings from the PBX drop anything malformed", () => {
  expect(
    parseColleagues([{ extension: "1001", name: "Sam · 1001" }, { extension: "bad one" }, 5, null]),
  ).toEqual([{ extension: "1001", name: "Sam" }]);
  expect(parseColleagues("nope")).toEqual([]);
  const ok = { id: "0123456789abcdef", title: "Sync", room: "sync-ab12", start: 5, created: 1, invited: ["1001", 7], guests: [], host: "Pat · 1002", hostExtension: "1002", mine: true };
  const list = parseMeetings([ok, { ...ok, id: "short" }, { ...ok, room: "-x" }]);
  expect(list).toHaveLength(1);
  expect(list[0]).toMatchObject({ invited: ["1001"], host: "Pat", mine: true });
});

test("the list shows live and coming meetings, soonest first", () => {
  const now = 1_000_000;
  const base = { id: "0123456789abcdef", title: "t", room: "r", invited: [], guests: [], host: "", hostExtension: "", mine: false };
  const list = [
    { ...base, id: "a".repeat(16), start: now + 7200, created: 0 },
    { ...base, id: "b".repeat(16), start: now + 60, created: 0 },
    { ...base, id: "c".repeat(16), start: 0, created: now - 600 },
    { ...base, id: "d".repeat(16), start: 0, created: now - 4 * 3600 },
    { ...base, id: "e".repeat(16), start: now - 2 * 3600, created: 0 },
  ];
  expect(upcoming(list, now).map((m) => m.id[0])).toEqual(["c", "b", "a"]);
});

test("a date input value becomes a time, and the default is the next full hour", () => {
  expect(startEpoch("nonsense")).toBeNull();
  expect(startEpoch("2026-12-22T15:30")).toBe(Math.floor(new Date("2026-12-22T15:30").getTime() / 1000));
  expect(nextHour(new Date(2026, 11, 22, 15, 30))).toBe("2026-12-22T16:00");
  expect(nextHour(new Date(2026, 11, 31, 23, 59))).toBe("2027-01-01T00:00");
});

test("the invitation names the link and the room", () => {
  const text = invitationText({ title: "Sync", room: "sync-ab12", start: 0 }, "Pat", "");
  expect(text).toContain("Pat invites you to: Sync");
  expect(text).toContain("yeyofone://meeting/sync-ab12");
  expect(text).not.toContain("undefined");
  expect(invitationText({ title: "Sync", room: "r", start: 5 }, "", "Mon 22 Dec, 15:30")).toContain("Mon 22 Dec, 15:30");
});

test("the link is a web page on the PBX once its address is known, and plain until then", () => {
  expect(meetingPageFrom("https://pbx.example.com/app/yeyofone/api.php")).toBe("https://pbx.example.com/app/yeyofone/meet.php");
  expect(meetingPageFrom("https://pbx.example.com:8443/x/api.php")).toBe("https://pbx.example.com:8443/x/meet.php");
  for (const bad of ["", "not a url", "http://pbx.example.com/app/yeyofone/api.php", "https://pbx.example.com/app/yeyofone/other.php"])
    expect(meetingPageFrom(bad)).toBe("");
  try {
    setMeetingPage("https://pbx.example.com/app/yeyofone/api.php");
    const link = meetingLink(" Sales Team ");
    expect(link).toBe("https://pbx.example.com/app/yeyofone/meet.php?room=sales%20team");
    expect(roomFromLink(link)).toBe("sales team");
    expect(invitationText({ title: "Sync", room: "sync-ab12", start: 0 }, "Pat", "")).toContain(
      "https://pbx.example.com/app/yeyofone/meet.php?room=sync-ab12",
    );
    // The old yeyofone:// link still works when pasted.
    expect(roomFromLink("yeyofone://meeting/sales%20team")).toBe("sales team");
  } finally {
    setMeetingPage("");
  }
  expect(meetingLink("Sync-ab12")).toBe("yeyofone://meeting/sync-ab12");
});

test("a pasted page link must be the meeting page and carry a usable room", () => {
  for (const bad of [
    "https://pbx.example.com/app/yeyofone/meet.php",
    "https://pbx.example.com/app/yeyofone/meet.php?room=",
    "https://pbx.example.com/app/yeyofone/meet.php?room=-x",
    "https://pbx.example.com/app/yeyofone/api.php?room=ok",
    "https://",
  ])
    expect(roomFromLink(bad)).toBeNull();
  expect(roomFromLink("HTTPS://pbx.example.com/a/meet.php?room=Sync-1&x=2")).toBe("sync-1");
});
