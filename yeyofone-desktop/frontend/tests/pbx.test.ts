import { test, expect } from "bun:test";
import {
  elapsed,
  groupLiveCalls,
  MODE_DIGIT,
  parseFaxes,
  parseForwarding,
  parseHotDesk,
  validDestination,
  validDesk,
  parseLegs,
  parseQueues,
  parseRingGroups,
  parsePbxStatus,
  parseVoicemails,
} from "../src/pbx";

const leg = (over: Record<string, unknown>) => ({
  uuid: "u",
  callUuid: "c",
  extension: "1001",
  direction: "inbound",
  state: "ACTIVE",
  createdEpoch: 100,
  callerName: "",
  callerNumber: "1001",
  destination: "1002",
  calleeName: "",
  calleeNumber: "",
  ...over,
});

test("live call legs become one row per extension with the other party", () => {
  const rows = groupLiveCalls(
    parseLegs([
      // 1001 called 1002: FreeSWITCH sees 1001's leg as inbound.
      leg({ extension: "1001", calleeName: "Maya" }),
      // FreeSWITCH rings 1002: outbound leg, the other party is the caller.
      leg({ extension: "1002", direction: "outbound", callerName: "Alex" }),
      leg({ extension: "1003", state: "RINGING", destination: "2000" }),
      leg({ extension: "1004", state: "HANGUP" }),
      leg({ extension: "1005" }),
      "junk",
    ]),
    ["1005"],
  );
  expect(rows).toEqual([
    { extension: "1001", other: "Maya", state: "talking", since: 100 },
    { extension: "1002", other: "Alex", state: "talking", since: 100 },
    { extension: "1003", other: "2000", state: "ringing", since: 100 },
  ]);
});

test("an extension's active leg wins over a ringing one", () => {
  const rows = groupLiveCalls(
    parseLegs([
      leg({ extension: "1001", state: "ACTIVE", calleeNumber: "1002" }),
      leg({ extension: "1001", state: "RINGING", destination: "1009" }),
    ]),
  );
  expect(rows).toEqual([
    { extension: "1001", other: "1002", state: "talking", since: 100 },
  ]);
});

test("status, voicemails, durations and mode keys", () => {
  const status = parsePbxStatus({
    url: "https://pbx/app/yeyofone/api.php",
    configured: true,
    hasPin: false,
    me: {
      domain: "d",
      extensions: ["1005", 3],
      liveCalls: true,
      voicemail: true,
    },
  })!;
  expect(status.me?.extensions).toEqual(["1005"]);
  expect(parsePbxStatus(null)).toBeNull();
  expect(
    parseVoicemails([{ uuid: "a", seconds: 12, callerNumber: "1002" }])[0],
  ).toMatchObject({ uuid: "a", seconds: 12, callerNumber: "1002" });
  expect(elapsed(100, 365_000)).toBe("4:25");
  expect(elapsed(500, 100_000)).toBe("0:00");
  expect(MODE_DIGIT).toEqual({ listen: "0", whisper: "2", barge: "3" });
});

test("ring groups, queues and fax boxes are read defensively", () => {
  const groups = parseRingGroups([
    {
      uuid: "g",
      name: "Sales",
      extension: "2000",
      strategy: "simultaneous",
      enabled: false,
      destinations: [{ number: "1001", delay: 0, timeout: 20 }, "junk"],
    },
    "junk",
  ]);
  expect(groups).toHaveLength(1);
  expect(groups[0].enabled).toBe(false);
  expect(groups[0].destinations).toEqual([
    { number: "1001", delay: 0, timeout: 20, enabled: true },
  ]);

  const queues = parseQueues([
    {
      uuid: "q",
      name: "Support",
      extension: "3000",
      waiting: 2,
      agents: [
        { uuid: "a", name: "Ann", id: "1005", status: "Available", mine: true },
      ],
    },
    { uuid: "r", name: "Billing", waiting: "many" },
  ]);
  expect(queues[0].waiting).toBe(2);
  expect(queues[0].agents[0].mine).toBe(true);
  expect(queues[1].waiting).toBeNull();
  expect(queues[1].agents).toEqual([]);

  const faxes = parseFaxes([
    {
      uuid: "f",
      name: "Office",
      extension: "9000",
      files: [
        { uuid: "x", direction: "sent", type: "pdf", remote: "555", epoch: 5 },
        { uuid: "y", direction: "other" },
      ],
    },
  ]);
  expect(faxes[0].files.map((f) => f.direction)).toEqual(["sent", "received"]);
  expect(parseFaxes(null)).toEqual([]);
});

test("hot desk state and desk numbers are checked", () => {
  const rows = parseHotDesk([
    {
      extension: "1005",
      signedIn: true,
      destinations: [{ number: "1001" }, {}],
    },
    { extension: "1006" },
    "junk",
  ]);
  expect(rows).toEqual([
    { extension: "1005", signedIn: true, desks: ["1001"] },
    { extension: "1006", signedIn: false, desks: [] },
  ]);
  expect(validDesk("1001", "1005") && validDesk("*97")).toBe(true);
  expect(validDesk("1005", "1005")).toBe(false);
  for (const bad of ["1", "10a1", "", "1".repeat(33)])
    expect(validDesk(bad)).toBe(false);
});

test("forwarding rules are read defensively and destinations are checked", () => {
  const rows = parseForwarding([
    {
      extension: "1005",
      all: { enabled: true, destination: "+447700900123" },
      busy: { enabled: true, destination: "" },
      noAnswer: { enabled: true, destination: "1001", ringSeconds: 20 },
      unreachable: "junk",
      doNotDisturb: true,
    },
    { extension: "1006", noAnswer: { ringSeconds: 9999 } },
    { extension: "" },
    "junk",
  ]);
  expect(rows).toHaveLength(2);
  const first = rows[0]!;
  expect(first.rules.all).toEqual({
    enabled: true,
    destination: "+447700900123",
  });
  // A rule with nowhere to go is off, whatever the PBX said.
  expect(first.rules.busy.enabled).toBe(false);
  expect(first.rules.no_answer).toEqual({ enabled: true, destination: "1001" });
  expect(first.rules.unreachable).toEqual({ enabled: false, destination: "" });
  expect(first.ringSeconds).toBe(20);
  expect(first.doNotDisturb).toBe(true);
  expect(first.followMe).toBe(false);
  expect(rows[1]!.ringSeconds).toBe(120);
  expect(parseForwarding(undefined)).toEqual([]);
  for (const ok of ["1001", "+447700900123", "*97", "00336"])
    expect(validDestination(ok)).toBe(true);
  for (const bad of ["", "1", "+", "12a", "1 2", "sip:1@x", "9".repeat(33)])
    expect(validDestination(bad)).toBe(false);
});
