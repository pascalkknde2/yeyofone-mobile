import { expect, test } from "bun:test";
import { parseHistory } from "../src/recentCalls";

const row = (durationSeconds: number) => ({
  id: "a",
  accountId: "a1",
  direction: "incoming",
  remoteParty: "1001",
  state: "ended",
  reason: "missed_call",
  sipCode: null,
  startedAtMs: 0,
  endedAtMs: null,
  durationSeconds,
  recordingId: "r",
  recordingAvailable: false,
  recordingCloud: false,
  recordingDeleted: false,
  recordingPendingDelete: false,
});
const reason = (durationSeconds: number) =>
  parseHistory(
    {
      schemaVersion: 1,
      requestId: "q",
      sequence: 0,
      data: [row(durationSeconds)],
    },
    "q",
  )[0]!.reason;

test("a saved call with talk time was not missed", () => {
  expect(reason(59)).toBe("remote_hangup");
  expect(reason(0)).toBe("missed_call");
});
