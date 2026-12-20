import { expect, test } from "bun:test";
import { deviceId, parsePass, validRoom } from "../src/meeting";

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
