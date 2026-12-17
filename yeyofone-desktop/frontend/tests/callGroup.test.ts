import { test, expect } from "bun:test";
import {
  callGroup,
  currentCall,
  initials,
  otherCall,
  waitingCall,
} from "../src/callGroup";
import type { CallStatus } from "../src/calls";

const call = (id: string, extra: Partial<CallStatus> = {}): CallStatus => ({
  id,
  accountId: "1005",
  startedAtMs: 0,
  destination: "100" + id.length,
  direction: "outgoing",
  caller: null,
  state: "connected",
  reason: null,
  sipCode: null,
  durationSeconds: 5,
  muted: false,
  audioActive: true,
  audioError: false,
  recording: false,
  held: false,
  transferPending: false,
  transferCode: 0,
  consultParentId: null,
  mergedWith: null,
  mediaEncrypted: null,
  ...extra,
});

test("no live call means no group", () => {
  expect(callGroup([])).toBeNull();
  expect(callGroup([call("a", { state: "ended" })])).toBeNull();
});

test("a single call", () => {
  expect(callGroup([call("a")])).toEqual({ kind: "single", call: call("a") });
});

test("a consultation pairs the held call with the new one", () => {
  const held = call("a", { held: true });
  const added = call("b", { consultParentId: "a" });
  expect(callGroup([added, held])).toEqual({
    kind: "consult",
    held,
    active: added,
  });
  // A finished consultation leaves just the original call.
  const done = call("b", { consultParentId: "a", state: "ended" });
  expect(callGroup([held, done])).toEqual({ kind: "single", call: held });
});

test("merged calls form a conference until one side ends", () => {
  const a = call("a", { mergedWith: "b" });
  const b = call("b", { mergedWith: "a" });
  expect(callGroup([a, b])).toEqual({ kind: "merged", calls: [a, b] });
  const gone = call("b", { mergedWith: "a", state: "ended" });
  expect(callGroup([a, gone])).toEqual({ kind: "single", call: a });
});

test("the current call prefers our outgoing call over its consultation leg", () => {
  const parent = call("a", { held: true });
  const child = call("b", { consultParentId: "a" });
  expect(currentCall([child, parent])).toBe(parent);
  const incoming = call("c", { direction: "incoming" });
  expect(currentCall([incoming])).toBe(incoming);
});

test("initials use the first two words", () => {
  expect(initials("Melisa Evance")).toBe("ME");
  expect(initials("1001")).toBe("1");
  expect(initials("")).toBe("?");
});

test("the call you are talking on is the main one, not the one on hold", () => {
  const held = call("a", { held: true, direction: "incoming", caller: "1001" });
  const talking = call("b", { direction: "incoming", caller: "1002" });
  expect(currentCall([held, talking])?.id).toBe("b");
  expect(currentCall([talking, held])?.id).toBe("b");
  // The same holds when the call on hold is outgoing.
  expect(currentCall([call("c", { held: true }), talking])?.id).toBe("b");
});

test("a ringing call is not the main call while another call is connected", () => {
  const ringing = call("r", { direction: "incoming", state: "incoming" });
  expect(currentCall([ringing, call("a")])?.id).toBe("a");
  expect(currentCall([ringing])?.id).toBe("r");
});

test("a consultation still groups a held call with its leg", () => {
  const held = call("a", { held: true });
  const added = call("b", { consultParentId: "a" });
  expect(callGroup([held, added])).toEqual({
    kind: "consult",
    held,
    active: added,
  });
});

test("otherCall finds the call on hold beside the main call", () => {
  const talking = call("b", { direction: "incoming" });
  const held = call("a", { held: true, direction: "incoming" });
  expect(otherCall([held, talking], talking)?.id).toBe("a");
  expect(otherCall([talking], talking)).toBeNull();
  expect(
    otherCall([call("x", { state: "ended" }), talking], talking),
  ).toBeNull();
  // A consultation leg and its parent are one group, not two calls.
  const parent = call("p", { held: true });
  const leg = call("l", { consultParentId: "p" });
  expect(otherCall([parent, leg], leg)).toBeNull();
  expect(otherCall([parent, leg], parent)).toBeNull();
  // Merged calls are a conference.
  const m1 = call("m1", { mergedWith: "m2" });
  expect(otherCall([m1, call("m2", { mergedWith: "m1" })], m1)).toBeNull();
});

test("waitingCall pairs a ringing call with the call in progress", () => {
  const ringing = call("r", { direction: "incoming", state: "incoming" });
  const active = call("a");
  expect(waitingCall([ringing, active])).toEqual({ ringing, current: active });
  expect(waitingCall([ringing])).toBeNull();
  expect(waitingCall([active])).toBeNull();
  expect(waitingCall([ringing, call("e", { state: "ended" })])).toBeNull();
});
