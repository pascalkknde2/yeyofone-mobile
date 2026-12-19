import { test, expect, beforeEach } from "bun:test";
import {
  addContact,
  checkContact,
  dialNumber,
  loadContacts,
  removeContact,
  saveContacts,
  searchContacts,
  updateContact,
  type Contact,
} from "../src/contactStore";

const store = new Map<string, string>();
beforeEach(() => {
  store.clear();
  (globalThis as { localStorage?: unknown }).localStorage = {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, v),
  };
});

const input = (name: string, number: string, extra = {}) => ({
  name,
  number,
  email: "",
  note: "",
  ...extra,
});

test("a contact needs a name and a phone number", () => {
  expect(checkContact(input("Ada", "+44 20 7946 0000"))).toBeNull();
  expect(checkContact(input("Front desk", "1005"))).toBeNull();
  expect(checkContact(input("  ", "1005"))).toBe("name");
  expect(checkContact(input("x".repeat(81), "1005"))).toBe("name");
  expect(checkContact(input("Ada", ""))).toBe("number");
  expect(checkContact(input("Ada", "call me"))).toBe("number");
  expect(checkContact(input("Ada", "()-"))).toBe("number");
});

test("adding keeps the list sorted by name and trims the entry", () => {
  let list: Contact[] = [];
  list = addContact(list, input("  Zoe ", " 1002 "), "z");
  list = addContact(list, input("adam", "1001"), "a");
  expect(list.map((c) => c.name)).toEqual(["adam", "Zoe"]);
  expect(list[1]?.number).toBe("1002");
});

test("an invalid entry changes nothing", () => {
  const list = addContact([], input("Ada", "1001"), "a");
  expect(addContact(list, input("", "1002"), "b")).toBe(list);
  expect(updateContact(list, "a", input("Ada", "nope"))).toBe(list);
  expect(updateContact(list, "missing", input("Ada", "1003"))).toBe(list);
});

test("a changed contact replaces the old one and keeps its id", () => {
  let list = addContact([], input("Ada", "1001"), "a");
  list = updateContact(list, "a", input("Ada Lovelace", "1009"));
  expect(list).toHaveLength(1);
  expect(list[0]).toMatchObject({
    id: "a",
    name: "Ada Lovelace",
    number: "1009",
  });
});

test("deleting removes only that contact", () => {
  let list = addContact([], input("Ada", "1001"), "a");
  list = addContact(list, input("Bob", "1002"), "b");
  expect(removeContact(list, "a").map((c) => c.id)).toEqual(["b"]);
});

test("search finds by name, number with or without spacing, email and note", () => {
  let list = addContact(
    [],
    input("Ada", "+44 20 7946 0000", {
      email: "ada@example.com",
      note: "Billing",
    }),
    "a",
  );
  list = addContact(list, input("Bob", "1002"), "b");
  expect(searchContacts(list, "").length).toBe(2);
  expect(searchContacts(list, "ADA").map((c) => c.id)).toEqual(["a"]);
  expect(searchContacts(list, "442079460000").map((c) => c.id)).toEqual(["a"]);
  expect(searchContacts(list, "7946").map((c) => c.id)).toEqual(["a"]);
  expect(searchContacts(list, "example.com").map((c) => c.id)).toEqual(["a"]);
  expect(searchContacts(list, "billing").map((c) => c.id)).toEqual(["a"]);
  expect(searchContacts(list, "nobody")).toEqual([]);
});

test("the dialer gets the number without spacing or punctuation", () => {
  expect(dialNumber("+44 (20) 7946-0000")).toBe("+442079460000");
  expect(dialNumber("1005")).toBe("1005");
});

test("contacts survive a restart and a changed contact reads back changed", () => {
  let list = addContact([], input("Ada", "1001"), "a");
  expect(saveContacts(list)).toBe(true);
  expect(loadContacts()).toEqual(list);
  list = updateContact(list, "a", input("Ada", "1099"));
  saveContacts(list);
  expect(loadContacts()[0]?.number).toBe("1099");
});

test("a new profile has no contacts, and damaged saved data gives an empty list", () => {
  expect(loadContacts()).toEqual([]);
  store.set("yeyofone.contacts", "{not json");
  expect(loadContacts()).toEqual([]);
  store.set("yeyofone.contacts", JSON.stringify({ a: 1 }));
  expect(loadContacts()).toEqual([]);
});

test("loading skips bad and duplicate entries but keeps the good ones", () => {
  store.set(
    "yeyofone.contacts",
    JSON.stringify([
      { id: "a", name: "Ada", number: "1001" },
      { id: "a", name: "Copy", number: "1002" },
      { id: "b", name: "", number: "1003" },
      { id: "c", name: "Cy", number: "not a number" },
      "text",
      null,
    ]),
  );
  expect(loadContacts().map((c) => c.id)).toEqual(["a"]);
});

test("a full or blocked store is reported, not thrown", () => {
  (globalThis as { localStorage?: unknown }).localStorage = {
    getItem: () => null,
    setItem: () => {
      throw new Error("quota");
    },
  };
  expect(saveContacts([])).toBe(false);
});
