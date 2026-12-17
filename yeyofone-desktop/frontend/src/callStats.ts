import type { HistoryEntry } from "./recentCalls";

export type Period = "today" | "week" | "lastWeek" | "month";

export type Range = { start: number; end: number };

/** Local calendar range of a period. Weeks run Monday to Sunday. `end` is exclusive. */
export function periodRange(period: Period, now: Date): Range {
  const day = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  const sinceMonday = (day.getDay() + 6) % 7;
  const at = (y: number, m: number, d: number) => new Date(y, m, d).getTime();
  switch (period) {
    case "today":
      return {
        start: day.getTime(),
        end: at(day.getFullYear(), day.getMonth(), day.getDate() + 1),
      };
    case "week": {
      const start = at(
        day.getFullYear(),
        day.getMonth(),
        day.getDate() - sinceMonday,
      );
      return {
        start,
        end: at(
          day.getFullYear(),
          day.getMonth(),
          day.getDate() - sinceMonday + 7,
        ),
      };
    }
    case "lastWeek": {
      const start = at(
        day.getFullYear(),
        day.getMonth(),
        day.getDate() - sinceMonday - 7,
      );
      return {
        start,
        end: at(day.getFullYear(), day.getMonth(), day.getDate() - sinceMonday),
      };
    }
    case "month":
      return {
        start: at(day.getFullYear(), day.getMonth(), 1),
        end: at(day.getFullYear(), day.getMonth() + 1, 1),
      };
  }
}

const ANSWERED_REASONS = ["local_hangup", "remote_hangup", "elsewhere"];

/** A call that connected: it has talk time, or ended because someone hung up. */
export function isAnswered(row: HistoryEntry): boolean {
  return (
    row.durationSeconds > 0 ||
    (row.reason !== null && ANSWERED_REASONS.includes(row.reason))
  );
}

/** An incoming call nobody answered. Calls you declined yourself are not missed. */
export function isMissed(row: HistoryEntry): boolean {
  return (
    row.direction === "incoming" &&
    !isAnswered(row) &&
    row.reason !== "declined"
  );
}

export type Bucket = { start: number; total: number; answered: number };
export type AccountTotals = {
  accountId: string;
  total: number;
  answered: number;
};

export type Stats = {
  range: Range;
  total: number;
  incoming: number;
  outgoing: number;
  answered: number;
  missed: number;
  /** Answered incoming calls out of incoming calls; null when there were none. */
  answerRate: number | null;
  talkSeconds: number;
  /** Average talk time of the answered calls; 0 when there were none. */
  averageSeconds: number;
  /** One bucket per hour (today) or per day (other periods). */
  buckets: Bucket[];
  accounts: AccountTotals[];
};

/**
 * Totals for one period. Only finished calls count, each once (by id), in the period they
 * started in. A call still ringing or talking shows in the recent list but not in these numbers.
 */
export function computeStats(
  rows: HistoryEntry[],
  period: Period,
  now: Date,
): Stats {
  const range = periodRange(period, now);
  const hourly = period === "today";
  const buckets: Bucket[] = [];
  for (
    let at = range.start;
    at < range.end;
    at = hourly
      ? at + 3_600_000 // an hour; a day with a clock change keeps 24 buckets of the local day
      : new Date(
          new Date(at).getFullYear(),
          new Date(at).getMonth(),
          new Date(at).getDate() + 1,
        ).getTime()
  )
    buckets.push({ start: at, total: 0, answered: 0 });
  const seen = new Set<string>();
  const accounts = new Map<string, AccountTotals>();
  let incoming = 0,
    outgoing = 0,
    answered = 0,
    missed = 0,
    answeredIncoming = 0,
    talk = 0;
  for (const row of rows) {
    if (row.state !== "ended" || seen.has(row.id)) continue;
    if (row.startedAtMs < range.start || row.startedAtMs >= range.end) continue;
    seen.add(row.id);
    const ok = isAnswered(row);
    if (row.direction === "incoming") incoming++;
    else outgoing++;
    if (ok) {
      answered++;
      talk += row.durationSeconds;
      if (row.direction === "incoming") answeredIncoming++;
    }
    if (isMissed(row)) missed++;
    let index = buckets.findIndex((b, i) => {
      const next = buckets[i + 1]?.start ?? range.end;
      return row.startedAtMs >= b.start && row.startedAtMs < next;
    });
    if (index < 0) index = 0;
    buckets[index]!.total++;
    if (ok) buckets[index]!.answered++;
    const account = accounts.get(row.accountId) ?? {
      accountId: row.accountId,
      total: 0,
      answered: 0,
    };
    account.total++;
    if (ok) account.answered++;
    accounts.set(row.accountId, account);
  }
  return {
    range,
    total: incoming + outgoing,
    incoming,
    outgoing,
    answered,
    missed,
    answerRate: incoming === 0 ? null : answeredIncoming / incoming,
    talkSeconds: talk,
    averageSeconds: answered === 0 ? 0 : Math.round(talk / answered),
    buckets,
    accounts: [...accounts.values()].sort((a, b) => b.total - a.total),
  };
}

/** "1 h 05 min", "12 min", "45 s". */
export function talkTime(seconds: number): string {
  if (seconds < 60) return `${seconds} s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} min`;
  return `${Math.floor(minutes / 60)} h ${String(minutes % 60).padStart(2, "0")} min`;
}
