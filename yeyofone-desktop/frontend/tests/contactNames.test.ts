import { beforeEach, expect, test } from "bun:test";
import { callName } from "../src/callGroup";
import {
  contactNameFor,
  partyKey,
  saveContacts,
  shownParty,
} from "../src/contactStore";
import type { CallStatus } from "../src/calls";

const store = new Map<string, string>();
beforeEach(() => {
  store.clear();
  (globalThis as { localStorage?: unknown }).localStorage = {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, v),
  };
});

const contact = (id: string, name: string, number: string) => ({
  id,
  name,
  number,
  email: "",
  note: "",
});
const call = (caller: string | null, destination = "1000"): CallStatus =>
  ({ caller, destination, direction: "incoming" }) as CallStatus;

test("numbers are compared without spacing or punctuation, and names are not numbers", () => {
  expect(partyKey(" +44 (20) 7946-0958 ")).toBe("+442079460958");
  expect(partyKey("1001")).toBe("1001");
  expect(partyKey("*97")).toBe("*97");
  for (const bad of ["", "  ", "Sam", "sip:1001@pbx", null, undefined])
    expect(partyKey(bad)).toBeNull();
});

test("a saved contact's name replaces the number, and anyone else stays as they are", () => {
  saveContacts([
    contact("a", "Sam Ndion", "+44 20 7946 0958"),
    contact("b", "Front desk", "1001"),
  ]);
  expect(contactNameFor("+442079460958")).toBe("Sam Ndion");
  expect(contactNameFor("1001")).toBe("Front desk");
  expect(contactNameFor("1002")).toBeNull();
  expect(shownParty("1001")).toBe("Front desk");
  expect(shownParty("1002")).toBe("1002");
  expect(shownParty("Unknown name")).toBe("Unknown name");
});

test("the call screens show the name for a caller or a dialled number", () => {
  saveContacts([contact("a", "Front desk", "1001")]);
  expect(callName(call("1001"))).toBe("Front desk");
  expect(callName(call(null, "1001"))).toBe("Front desk");
  expect(callName(call("1005"))).toBe("1005");
  expect(callName(call("Dana <1001>"))).toBe("Dana <1001>");
});

test("the first contact with a number keeps it, and edits show at once", () => {
  saveContacts([contact("a", "First", "1001"), contact("b", "Second", "1001")]);
  expect(contactNameFor("1001")).toBe("First");
  saveContacts([contact("a", "Renamed", "1001")]);
  expect(contactNameFor("1001")).toBe("Renamed");
  saveContacts([]);
  expect(contactNameFor("1001")).toBeNull();
});

test("a damaged saved list or missing storage shows plain numbers", () => {
  store.set("yeyofone.contacts", "{not json");
  expect(contactNameFor("1001")).toBeNull();
  delete (globalThis as { localStorage?: unknown }).localStorage;
  expect(shownParty("1001")).toBe("1001");
});
