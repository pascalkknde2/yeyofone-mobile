import { test, expect } from "bun:test";
import {
  computeStats,
  isAnswered,
  isMissed,
  periodRange,
  talkTime,
} from "../src/callStats";
import type { HistoryEntry } from "../src/recentCalls";

// Wednesday 15 July 2026, local time.
const now = new Date(2026, 6, 15, 14, 30);
const at = (y: number, m: number, d: number, h = 12) =>
  new Date(y, m, d, h).getTime();

const row = (id: string, extra: Partial<HistoryEntry> = {}): HistoryEntry => ({
  id,
  accountId: "a1",
  direction: "incoming",
  remoteParty: "1001",
  state: "ended",
  reason: "remote_hangup",
  sipCode: null,
  startedAtMs: at(2026, 6, 15),
  endedAtMs: at(2026, 6, 15),
  durationSeconds: 60,
  recordingId: "r",
  recordingAvailable: false,
  recordingCloud: false,
  recordingDeleted: false,
  recordingPendingDelete: false,
  ...extra,
});

test("period ranges follow the local calendar, weeks Monday to Sunday", () => {
  const day = periodRange("today", now);
  expect(new Date(day.start).getDate()).toBe(15);
  expect(day.end - day.start).toBe(86_400_000);
  const week = periodRange("week", now);
  expect(new Date(week.start).getDay()).toBe(1);
  expect(new Date(week.start).getDate()).toBe(13);
  expect(new Date(week.end).getDate()).toBe(20);
  const last = periodRange("lastWeek", now);
  expect(new Date(last.start).getDate()).toBe(6);
  expect(last.end).toBe(week.start);
  const month = periodRange("month", now);
  expect(new Date(month.start).getDate()).toBe(1);
  expect(new Date(month.end).getMonth()).toBe(7);
  // A Sunday still belongs to the week that started on the previous Monday.
  const sunday = periodRange("week", new Date(2026, 6, 19, 23, 59));
  expect(new Date(sunday.start).getDate()).toBe(13);
});

test("a new profile has empty numbers, not sample ones", () => {
  const stats = computeStats([], "week", now);
  expect(stats.total).toBe(0);
  expect(stats.answerRate).toBeNull();
  expect(stats.talkSeconds).toBe(0);
  expect(stats.buckets).toHaveLength(7);
  expect(stats.accounts).toEqual([]);
});

test("a finished call counts once, even if it appears twice", () => {
  const stats = computeStats([row("x"), row("x")], "today", now);
  expect(stats.total).toBe(1);
  expect(stats.answered).toBe(1);
  expect(stats.talkSeconds).toBe(60);
});

test("a call still in progress is not counted yet", () => {
  const live = row("live", { state: "connected", reason: null });
  expect(computeStats([live], "today", now).total).toBe(0);
  expect(computeStats([{ ...live, state: "ended" }], "today", now).total).toBe(
    1,
  );
});

test("a call counts in the period it started in", () => {
  const rows = [
    row("today"),
    row("monday", { startedAtMs: at(2026, 6, 13, 9) }),
    row("last-week", { startedAtMs: at(2026, 6, 10) }),
    row("last-month", { startedAtMs: at(2026, 5, 30) }),
  ];
  expect(computeStats(rows, "today", now).total).toBe(1);
  expect(computeStats(rows, "week", now).total).toBe(2);
  expect(computeStats(rows, "lastWeek", now).total).toBe(1);
  expect(computeStats(rows, "month", now).total).toBe(3);
  // A call that started just before midnight stays on its own day.
  const late = row("late", {
    startedAtMs: new Date(2026, 6, 14, 23, 59).getTime(),
  });
  expect(computeStats([late], "today", now).total).toBe(0);
  expect(computeStats([late], "week", now).total).toBe(1);
});

test("answered, missed, declined and outgoing calls are told apart", () => {
  const rows = [
    row("a"),
    row("missed", { reason: "missed_call", durationSeconds: 0 }),
    row("declined", { reason: "declined", durationSeconds: 0 }),
    row("out-ok", { direction: "outgoing", durationSeconds: 30 }),
    row("out-busy", {
      direction: "outgoing",
      reason: "busy",
      durationSeconds: 0,
    }),
  ];
  expect(isAnswered(rows[0]!)).toBe(true);
  expect(isMissed(rows[1]!)).toBe(true);
  expect(isMissed(rows[2]!)).toBe(false);
  expect(isMissed(rows[4]!)).toBe(false);
  const stats = computeStats(rows, "today", now);
  expect(stats.total).toBe(5);
  expect(stats.incoming).toBe(3);
  expect(stats.outgoing).toBe(2);
  expect(stats.answered).toBe(2);
  expect(stats.missed).toBe(1);
  // 1 answered of 3 incoming.
  expect(stats.answerRate).toBeCloseTo(1 / 3);
  expect(stats.talkSeconds).toBe(90);
  expect(stats.averageSeconds).toBe(45);
});

test("a call that connected for under a second still counts as answered", () => {
  expect(
    isAnswered(row("q", { durationSeconds: 0, reason: "local_hangup" })),
  ).toBe(true);
  expect(isAnswered(row("n", { durationSeconds: 0, reason: "busy" }))).toBe(
    false,
  );
});

test("buckets split the day by hour and the week by day", () => {
  const rows = [
    row("9", { startedAtMs: at(2026, 6, 15, 9) }),
    row("9b", { startedAtMs: at(2026, 6, 15, 9) }),
    row("17", {
      startedAtMs: at(2026, 6, 15, 17),
      reason: "busy",
      durationSeconds: 0,
    }),
  ];
  const today = computeStats(rows, "today", now);
  expect(today.buckets).toHaveLength(24);
  expect(today.buckets[9]).toMatchObject({ total: 2, answered: 2 });
  expect(today.buckets[17]).toMatchObject({ total: 1, answered: 0 });
  const week = computeStats(rows, "week", now);
  expect(week.buckets).toHaveLength(7);
  expect(week.buckets[2]!.total).toBe(3); // Wednesday
  expect(computeStats([], "month", now).buckets).toHaveLength(31);
});

test("totals are grouped per account, busiest first", () => {
  const rows = [
    row("1", { accountId: "b" }),
    row("2", { accountId: "a" }),
    row("3", { accountId: "a", reason: "busy", durationSeconds: 0 }),
  ];
  expect(computeStats(rows, "today", now).accounts).toEqual([
    { accountId: "a", total: 2, answered: 1 },
    { accountId: "b", total: 1, answered: 1 },
  ]);
});

test("talk time is shown in readable units", () => {
  expect(talkTime(0)).toBe("0 s");
  expect(talkTime(45)).toBe("45 s");
  expect(talkTime(720)).toBe("12 min");
  expect(talkTime(3900)).toBe("1 h 05 min");
});
