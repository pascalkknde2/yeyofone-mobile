import { expect, test } from "bun:test";
import {
  baseName,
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
