"use client";

import { useNow } from "@/lib/clock";
import type { Call } from "@/lib/phone";
import { duration, isMissed, startOfDay, summarize } from "@/lib/stats";
import { nameFor, type Data } from "@/lib/store";
import Icon from "./icons";
import Stat from "./Stat";
import { clock, heading, secondary, widePane } from "./ui";

export default function Monitor({ data, calls, status, ready, onCall }: { data: Data; calls: Call[]; status: string; ready: boolean; onCall: (n: string) => void }) {
  const now = useNow();
  const today = data.history.filter((e) => e.startedAt >= startOfDay(now));
  const sum = summarize(today);
  const missed = data.history.filter(isMissed).slice(0, 5);
  const time = (at: number) => new Date(at).toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });

  return (
    <main className={widePane}>
      <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
        <Stat label="Line" value={status} tone={ready ? "text-[#1f7a43]" : "text-red-600"} />
        <Stat label="Calls now" value={calls.length} />
        <Stat label="Calls today" value={sum.total} note={`${sum.inbound} in · ${sum.outbound} out`} />
        <Stat label="Missed today" value={sum.missed} tone={sum.missed ? "text-red-600" : "text-navy"} note={`${duration(sum.talk)} talked today`} />
      </div>
      <div className="grid gap-6 xl:grid-cols-2">
        <section className="space-y-3">
          <h2 className={heading}>Live calls</h2>
          {calls.length === 0 ? (
            <p className="rounded-3xl bg-panel p-5 text-slate-500">No calls right now.</p>
          ) : (
            <ul className="space-y-2">
              {calls.map((call) => (
                <li key={call.id} className="flex items-center gap-3 rounded-3xl bg-panel p-4">
                  <Icon name="phone" className="size-5 text-[#1f7a43]" />
                  <span className="min-w-0 flex-1 truncate font-bold text-navy">{nameFor(data, call.number, call.name)}</span>
                  <span className="text-sm text-slate-500 tabular-nums">
                    {call.state === "ringing" ? "Ringing" : call.held ? "On hold" : clock(Math.max(0, Math.floor((now - (call.answeredAt ?? now)) / 1000)))}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </section>
        <section className="space-y-3">
          <h2 className={heading}>Recent missed calls</h2>
          {missed.length === 0 ? (
            <p className="rounded-3xl bg-panel p-5 text-slate-500">No missed calls.</p>
          ) : (
            <ul className="space-y-2">
              {missed.map((entry) => (
                <li key={entry.id} className="flex items-center gap-3 rounded-3xl bg-panel p-4">
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-bold text-navy">{nameFor(data, entry.number, entry.name)}</span>
                    <span className="text-sm text-slate-500">{time(entry.startedAt)}</span>
                  </span>
                  <button className={secondary} disabled={!ready} onClick={() => onCall(entry.number)}>Return call</button>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
      <p className="text-sm text-slate-500">Shows this extension in this browser. A view of every extension needs a connection to the phone system that is not built yet.</p>
    </main>
  );
}
