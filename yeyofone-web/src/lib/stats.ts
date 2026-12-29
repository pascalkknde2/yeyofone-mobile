import type { HistoryEntry } from "./store";

export const isMissed = (e: HistoryEntry) => e.direction === "incoming" && !e.answered;

export function summarize(entries: HistoryEntry[]) {
  const answered = entries.filter((e) => e.answered);
  const talk = answered.reduce((sum, e) => sum + e.seconds, 0);
  return {
    total: entries.length,
    inbound: entries.filter((e) => e.direction === "incoming").length,
    outbound: entries.filter((e) => e.direction === "outgoing").length,
    answered: answered.length,
    missed: entries.filter(isMissed).length,
    talk,
    average: answered.length ? Math.round(talk / answered.length) : 0,
    answerRate: entries.length ? Math.round((answered.length / entries.length) * 100) : 0,
  };
}

export const startOfDay = (at: number) => new Date(at).setHours(0, 0, 0, 0);

/** Midnight of each of the last `days` days, oldest first. Calendar days, so clock changes are safe. */
export function lastDays(days: number, now: number) {
  return Array.from({ length: days }, (_, i) => {
    const date = new Date(startOfDay(now));
    date.setDate(date.getDate() - (days - 1 - i));
    return date.getTime();
  });
}

export function duration(seconds: number) {
  const hours = Math.floor(seconds / 3600);
  const minutes = Math.floor((seconds % 3600) / 60);
  return hours ? `${hours}h ${minutes}m` : minutes ? `${minutes}m ${seconds % 60}s` : `${seconds}s`;
}
