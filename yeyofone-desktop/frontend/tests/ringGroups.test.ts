import { expect, test } from "bun:test";
import type { RingGroup } from "../src/pbx";
import {
  blankDestination,
  changed,
  checkDraft,
  draftFrom,
  draftPayload,
} from "../src/ringGroups";

const group: RingGroup = {
  uuid: "11111111-1111-4111-8111-111111111111",
  name: "Sales",
  extension: "7000",
  strategy: "simultaneous",
  enabled: true,
  description: "",
  destinations: [
    { number: "1001", delay: 0, timeout: 30, enabled: true },
    { number: "1002", delay: 10, timeout: 20, enabled: false },
  ],
};

test("a group becomes an editable draft and back, unchanged", () => {
  const draft = draftFrom(group);
  expect(draft.destinations[1]).toEqual({
    number: "1002",
    delay: "10",
    timeout: "20",
    enabled: false,
  });
  expect(changed(group, draft)).toBe(false);
  expect(checkDraft(draft)).toBeNull();
  expect(draftPayload(draft).destinations[1]).toEqual({
    number: "1002",
    delay: 10,
    timeout: 20,
    enabled: false,
  });
});

test("a change is noticed", () => {
  const draft = draftFrom(group);
  draft.destinations[0].number = "1003";
  expect(changed(group, draft)).toBe(true);
  expect(changed(group, { ...draftFrom(group), strategy: "sequence" })).toBe(
    true,
  );
});

test("a new destination rings at once for 30 seconds but needs a number", () => {
  const draft = draftFrom(group);
  draft.destinations.push(blankDestination());
  expect(draft.destinations[2]).toEqual({
    number: "",
    delay: "0",
    timeout: "30",
    enabled: true,
  });
  expect(checkDraft(draft)).toBe("number");
});

test("what the PBX would refuse is caught first", () => {
  const with_ = (patch: Partial<ReturnType<typeof blankDestination>>) => {
    const d = draftFrom(group);
    d.destinations[0] = { ...d.destinations[0], ...patch };
    return checkDraft(d);
  };
  expect(with_({ number: "10 01" })).toBe("number");
  expect(with_({ number: "1001;9" })).toBe("number");
  expect(with_({ number: "+441234567890" })).toBeNull();
  expect(with_({ delay: "301" })).toBe("delay");
  expect(with_({ delay: "-1" })).toBe("delay");
  expect(with_({ delay: "" })).toBe("delay");
  expect(with_({ timeout: "4" })).toBe("timeout");
  expect(with_({ timeout: "301" })).toBe("timeout");
  expect(with_({ number: "1002" })).toBe("duplicate");
  expect(checkDraft({ ...draftFrom(group), strategy: "chaos" })).toBe(
    "strategy",
  );
  const many = draftFrom(group);
  many.destinations = Array.from({ length: 31 }, (_, i) => ({
    number: String(3000 + i),
    delay: "0",
    timeout: "30",
    enabled: true,
  }));
  expect(checkDraft(many)).toBe("many");
});

test("an emptied group can be saved", () => {
  const draft = { ...draftFrom(group), destinations: [] };
  expect(checkDraft(draft)).toBeNull();
  expect(draftPayload(draft).destinations).toEqual([]);
});
