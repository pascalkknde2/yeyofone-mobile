// Editing a ring group: the draft shown in the editor, its checks, and what is sent to the PBX.

import type { RingGroup } from "./pbx";

export const STRATEGIES = [
  "simultaneous",
  "sequence",
  "enterprise",
  "rollover",
  "random",
] as const;
export type Strategy = (typeof STRATEGIES)[number];

export type DraftDestination = {
  number: string;
  delay: string;
  timeout: string;
  enabled: boolean;
};

export type RingGroupDraft = {
  strategy: string;
  destinations: DraftDestination[];
};

export type DraftProblem =
  "number" | "delay" | "timeout" | "duplicate" | "many" | "strategy";

export const MAX_DESTINATIONS = 30;
export const MAX_DELAY = 300;
export const MIN_TIMEOUT = 5;
export const MAX_TIMEOUT = 300;

/** The group's destinations as editable text, in the order they ring. */
export function draftFrom(group: RingGroup): RingGroupDraft {
  return {
    strategy: group.strategy,
    destinations: group.destinations.map((d) => ({
      number: d.number,
      delay: String(d.delay),
      timeout: String(d.timeout),
      enabled: d.enabled,
    })),
  };
}

/** A destination to add: it rings at once for 30 seconds. */
export function blankDestination(): DraftDestination {
  return { number: "", delay: "0", timeout: "30", enabled: true };
}

const wholeNumber = /^[0-9]{1,3}$/;

/** What is wrong with the draft, or null when it can be saved. */
export function checkDraft(draft: RingGroupDraft): DraftProblem | null {
  if (!(STRATEGIES as readonly string[]).includes(draft.strategy))
    return "strategy";
  if (draft.destinations.length > MAX_DESTINATIONS) return "many";
  const seen = new Set<string>();
  for (const d of draft.destinations) {
    const number = d.number.trim();
    if (!/^[0-9*#+]{1,32}$/.test(number)) return "number";
    if (!wholeNumber.test(d.delay.trim()) || Number(d.delay) > MAX_DELAY)
      return "delay";
    const timeout = Number(d.timeout);
    if (
      !wholeNumber.test(d.timeout.trim()) ||
      timeout < MIN_TIMEOUT ||
      timeout > MAX_TIMEOUT
    )
      return "timeout";
    if (seen.has(number)) return "duplicate";
    seen.add(number);
  }
  return null;
}

/** The request body for the PBX: only call this when `checkDraft` says null. */
export function draftPayload(draft: RingGroupDraft) {
  return {
    strategy: draft.strategy,
    destinations: draft.destinations.map((d) => ({
      number: d.number.trim(),
      delay: Number(d.delay),
      timeout: Number(d.timeout),
      enabled: d.enabled,
    })),
  };
}

/** True when the draft differs from what the PBX has. */
export function changed(group: RingGroup, draft: RingGroupDraft): boolean {
  return JSON.stringify(draftFrom(group)) !== JSON.stringify(draft);
}
