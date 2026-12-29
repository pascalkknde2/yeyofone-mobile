"use client";

import { useState } from "react";
import { useNow } from "@/lib/clock";
import { duration, lastDays, startOfDay, summarize } from "@/lib/stats";
import { nameFor, type Data } from "@/lib/store";
import BarChart from "./BarChart";
import Stat from "./Stat";
import { widePane } from "./ui";

export default function Analytics({ data }: { data: Data }) {
  const [days, setDays] = useState(7);
  const now = useNow(60_000);
  const dates = lastDays(days, now);
  const entries = data.history.filter((e) => e.startedAt >= dates[0]);
  const sum = summarize(entries);

  const perDay = dates.map((date, i) => ({
    label: new Date(date).toLocaleDateString([], { weekday: "short", month: "short", day: "numeric" }),
    // Thin out the axis labels on longer ranges.
    tick: (dates.length - 1 - i) % Math.ceil(days / 7) === 0 ? String(new Date(date).getDate()) : "",
    value: entries.filter((e) => startOfDay(e.startedAt) === date).length,
  }));
  const perHour = Array.from({ length: 24 }, (_, hour) => ({
    label: `${String(hour).padStart(2, "0")}:00`,
    tick: hour % 6 === 0 ? String(hour).padStart(2, "0") : "",
    value: entries.filter((e) => new Date(e.startedAt).getHours() === hour).length,
  }));
  const numbers = [...new Set(entries.map((e) => e.number))]
    .map((number) => ({ number, ...summarize(entries.filter((e) => e.number === number)) }))
    .sort((a, b) => b.total - a.total)
    .slice(0, 5);

  return (
    <main className={widePane}>
      <div className="inline-flex rounded-full bg-[#eeeef8] text-sm" role="group" aria-label="Period">
        {[7, 14, 30].map((n) => (
          <button key={n} onClick={() => setDays(n)} aria-pressed={days === n} className={`rounded-full px-6 py-2 font-medium ${days === n ? "bg-navy text-white" : "text-navy"}`}>
            {n} days
          </button>
        ))}
      </div>
      <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
        <Stat label="Calls" value={sum.total} note={`${sum.inbound} in · ${sum.outbound} out`} />
        <Stat label="Answered" value={`${sum.answerRate}%`} note={`${sum.answered} of ${sum.total}`} />
        <Stat label="Missed" value={sum.missed} />
        <Stat label="Talk time" value={duration(sum.talk)} note={`${duration(sum.average)} on average`} />
      </div>
      <div className="grid gap-4 xl:grid-cols-2">
        <BarChart title="Calls per day" rows={perDay} />
        <BarChart title="Calls by hour of day" rows={perHour} />
      </div>
      <section className="rounded-3xl bg-panel p-5">
        <h3 className="font-bold text-navy">Most called and calling</h3>
        {numbers.length === 0 ? (
          <p className="mt-2 text-slate-500">No calls in this period.</p>
        ) : (
          <table className="mt-3 w-full text-sm">
            <thead className="text-left text-slate-500">
              <tr>
                <th className="py-1 font-medium">Number</th>
                <th className="text-right font-medium">Calls</th>
                <th className="text-right font-medium">Missed</th>
                <th className="text-right font-medium">Talk time</th>
              </tr>
            </thead>
            <tbody className="tabular-nums">
              {numbers.map((row) => (
                <tr key={row.number} className="border-t border-slate-200">
                  <td className="py-2 font-bold text-navy">{nameFor(data, row.number)}</td>
                  <td className="text-right">{row.total}</td>
                  <td className="text-right">{row.missed}</td>
                  <td className="text-right">{duration(row.talk)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
      <p className="text-sm text-slate-500">Counts the calls this browser has seen for this extension (the latest 200 at most).</p>
    </main>
  );
}
