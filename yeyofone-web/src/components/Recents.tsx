"use client";

import { useState } from "react";
import { nameFor, updateData, type Data, type HistoryEntry } from "@/lib/store";
import Icon, { Avatar } from "./icons";
import { clock, detailPane, heading, input, listPane, rowClass, secondary } from "./ui";

const isMissed = (e: HistoryEntry) => e.direction === "incoming" && !e.answered;
const kind = (e: HistoryEntry) => (isMissed(e) ? "Missed call" : e.direction === "incoming" ? "Inbound call" : "Outbound call");
const day = (at: number) => new Date(at).toLocaleDateString([], { weekday: "short", month: "short", day: "numeric" });
const moment = (at: number) => new Date(at).toLocaleString([], { weekday: "short", month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });

export default function Recents({ account, data, ready, onCall, onChat }: { account: string; data: Data; ready: boolean; onCall: (n: string) => void; onChat: (n: string) => void }) {
  const [missedOnly, setMissedOnly] = useState(false);
  const [query, setQuery] = useState("");
  const [picked, setPicked] = useState("");
  const shown = data.history.filter(
    (e) => (!missedOnly || isMissed(e)) && `${nameFor(data, e.number, e.name)} ${e.number}`.toLowerCase().includes(query.toLowerCase()),
  );
  const entry = shown.find((e) => e.id === picked) ?? shown[0];
  const saved = entry && data.contacts.some((c) => c.number === entry.number);

  return (
    <>
      <aside className={`${listPane} space-y-3`}>
        <div className="inline-flex rounded-full bg-[#eeeef8] text-sm">
          {[false, true].map((missed) => (
            <button key={String(missed)} onClick={() => setMissedOnly(missed)} aria-pressed={missedOnly === missed} className={`rounded-full px-7 py-2 font-medium ${missedOnly === missed ? "bg-navy text-white" : "text-navy"}`}>
              {missed ? "Missed" : "All"}
            </button>
          ))}
        </div>
        <input className={input} value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search calls" aria-label="Search calls" />
        {shown.length === 0 && <p className="px-4 text-slate-500">{data.history.length ? "No matches." : "No calls yet."}</p>}
        <ul className="space-y-1">
          {shown.map((e) => (
            <li key={e.id}>
              <button className={rowClass(e.id === entry?.id)} onClick={() => setPicked(e.id)} aria-current={e.id === entry?.id || undefined}>
                <Icon name="phone" className={`size-5 shrink-0 ${isMissed(e) ? "text-red-500" : "text-slate-400"}`} />
                <span className="min-w-0 flex-1">
                  <span className="block truncate font-extrabold text-navy">{nameFor(data, e.number, e.name)}</span>
                  <span className={`block text-sm ${isMissed(e) ? "text-red-500" : "text-slate-500"}`}>{kind(e)} {e.direction === "incoming" ? "↙" : "↗"}</span>
                </span>
                <span className="text-xs text-slate-500">{day(e.startedAt)}</span>
              </button>
            </li>
          ))}
        </ul>
      </aside>
      <main className={detailPane}>
        {!entry ? (
          <p className="text-slate-500">Your calls appear here.</p>
        ) : (
          <>
            <div className="flex flex-wrap items-center gap-5 rounded-[2.5rem] bg-panel p-6">
              <Avatar label={nameFor(data, entry.number, entry.name)} className="size-20 text-3xl" />
              <div className="min-w-0 flex-1">
                <p className="truncate text-3xl font-extrabold text-navy">{entry.number}</p>
                <p className="text-slate-500">{nameFor(data, entry.number, entry.name) === entry.number ? kind(entry) : nameFor(data, entry.number, entry.name)}</p>
              </div>
              <button className="flex size-16 items-center justify-center rounded-full bg-[#2a9d55] text-white shadow-lg shadow-emerald-600/30 disabled:opacity-50" disabled={!ready} onClick={() => onCall(entry.number)} aria-label="Call back">
                <Icon name="phone" />
              </button>
            </div>
            <div className="flex flex-wrap gap-2">
              <button className={secondary} onClick={() => onChat(entry.number)}>Send a message</button>
              {!saved && (
                <button className={secondary} onClick={() => updateData(account, (d) => ({ ...d, contacts: [...d.contacts, { id: entry.number, number: entry.number, name: entry.name || entry.number }] }))}>Save contact</button>
              )}
            </div>
            <h2 className={heading}>Calls with this number</h2>
            <ul className="space-y-3">
              {data.history.filter((e) => e.number === entry.number).slice(0, 10).map((e) => (
                <li key={e.id} className="flex flex-wrap gap-x-6 text-sm text-slate-500">
                  <span className={isMissed(e) ? "text-red-500" : ""}>{kind(e)}</span>
                  <span>{moment(e.startedAt)}</span>
                  <span>{e.answered ? clock(e.seconds) : isMissed(e) ? "" : "Not connected"}</span>
                </li>
              ))}
            </ul>
          </>
        )}
      </main>
    </>
  );
}
