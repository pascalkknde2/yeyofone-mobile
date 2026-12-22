import type { CallStatus } from "./calls";
import { contactNameFor } from "./contactStore";

// What the call screens show: one call, a call plus a consultation leg
// (the first call waits on hold), or two calls merged into a conference.
export type CallGroup =
  | { kind: "single"; call: CallStatus }
  | { kind: "consult"; held: CallStatus; active: CallStatus }
  | { kind: "merged"; calls: [CallStatus, CallStatus] };

const live = (c: CallStatus) => c.state !== "ended";

const hasLiveChild = (rows: CallStatus[], call: CallStatus) =>
  rows.some((c) => c.consultParentId === call.id && live(c));

// The main call. With two calls (call waiting) it is the one you are talking on: not a call on
// hold and not one still ringing. Then an outgoing call that isn't a consultation leg, then an
// incoming one. A call on hold still counts when its consultation leg is the one talking.
export function currentCall(rows: CallStatus[]) {
  const mains = rows.filter((c) => live(c) && c.consultParentId === null);
  const talking = mains.filter(
    (c) => (!c.held || hasLiveChild(rows, c)) && c.state !== "incoming",
  );
  const first = (list: CallStatus[]) =>
    list.find((c) => c.direction === "outgoing") ??
    list.find((c) => c.direction === "incoming");
  return first(talking) ?? first(mains);
}

// A second, unrelated call that is connected next to the main one: the one on hold during call
// waiting. Consultation legs and merged calls belong to their own group and are not returned.
export function otherCall(rows: CallStatus[], main: CallStatus) {
  if (main.consultParentId !== null || main.mergedWith !== null) return null;
  return (
    rows.find(
      (c) =>
        live(c) &&
        c.id !== main.id &&
        c.consultParentId === null &&
        c.mergedWith === null &&
        c.state === "connected" &&
        !hasLiveChild(rows, c),
    ) ?? null
  );
}

// The call that is ringing while another call is in progress: the call waiting prompt.
export function waitingCall(rows: CallStatus[]) {
  const ringing = rows.find(
    (c) => c.direction === "incoming" && c.state === "incoming",
  );
  if (!ringing) return null;
  const current =
    rows.find(
      (c) => live(c) && c.id !== ringing.id && c.state !== "incoming",
    ) ?? null;
  return current ? { ringing, current } : null;
}

export function callGroup(rows: CallStatus[]): CallGroup | null {
  for (const call of rows) {
    if (!live(call) || !call.mergedWith) continue;
    const partner = rows.find((c) => c.id === call.mergedWith && live(c));
    if (partner) return { kind: "merged", calls: [call, partner] };
  }
  const call = currentCall(rows);
  if (!call) return null;
  const child = rows.find((c) => c.consultParentId === call.id && live(c));
  return child
    ? { kind: "consult", held: call, active: child }
    : { kind: "single", call };
}

/** Who the call is with: the saved contact's name when the number is in Contacts, else what the call carries. */
export function callName(call: CallStatus) {
  const party = call.caller || call.destination;
  return contactNameFor(party) ?? party;
}

export function initials(name: string) {
  return (
    name
      .split(/[\s.\-_]+/)
      .filter(Boolean)
      .slice(0, 2)
      .map((part) => part[0])
      .join("")
      .toUpperCase() || "?"
  );
}
