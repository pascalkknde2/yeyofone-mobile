"use client";

import { useEffect, useState } from "react";
import type { Call, Phone } from "@/lib/phone";
import { nameFor, type Data } from "@/lib/store";
import Keypad from "./Keypad";
import { card, clock, input, secondary } from "./ui";

export default function CallPanel({ phone, calls, data, onError }: { phone: Phone; calls: Call[]; data: Data; onError: (e: unknown) => void }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  return (
    <section aria-label="Calls" className="space-y-3">
      {calls.map((call) => (
        <CallCard key={call.id} phone={phone} call={call} others={calls.filter((c) => c.id !== call.id && c.state === "active")} data={data} now={now} onError={onError} />
      ))}
    </section>
  );
}

function CallCard({ phone, call, others, data, now, onError }: { phone: Phone; call: Call; others: Call[]; data: Data; now: number; onError: (e: unknown) => void }) {
  const [panel, setPanel] = useState<"keypad" | "transfer" | null>(null);
  const [target, setTarget] = useState("");
  const run = (action: () => unknown) => void Promise.resolve().then(action).catch(onError);
  const incoming = call.direction === "incoming";
  const active = call.state === "active";
  const status = !active
    ? incoming ? "Incoming call" : "Calling…"
    : call.held ? "On hold" : clock(Math.max(0, Math.floor((now - (call.answeredAt ?? now)) / 1000)));

  return (
    <article className={`${card} space-y-3 p-4 ${!active && incoming ? "ring-2 ring-emerald-500" : ""}`}>
      <div>
        <p className="text-2xl font-extrabold text-navy">{nameFor(data, call.number, call.name)}</p>
        <p className="text-sm text-slate-500" aria-live="polite">{call.number} · {status}</p>
      </div>
      <div className="flex flex-wrap gap-2">
        {!active && incoming && (
          <button className="rounded-full bg-[#2a9d55] px-5 py-2 font-medium text-white" onClick={() => run(() => phone.answer(call.id))}>Answer</button>
        )}
        {active && (
          <>
            <button className={secondary} aria-pressed={call.muted} onClick={() => run(() => phone.setMuted(call.id, !call.muted))}>{call.muted ? "Unmute" : "Mute"}</button>
            <button className={secondary} aria-pressed={call.held} onClick={() => run(() => phone.setHeld(call.id, !call.held))}>{call.held ? "Resume" : "Hold"}</button>
            <button className={secondary} aria-expanded={panel === "keypad"} onClick={() => setPanel(panel === "keypad" ? null : "keypad")}>Keypad</button>
            <button className={secondary} aria-expanded={panel === "transfer"} onClick={() => setPanel(panel === "transfer" ? null : "transfer")}>Transfer</button>
          </>
        )}
        <button className="rounded-full bg-red-600 px-5 py-2 font-medium text-white" onClick={() => run(() => phone.hangup(call.id))}>
          {!active && incoming ? "Decline" : "Hang up"}
        </button>
      </div>
      {active && panel === "keypad" && <div className="max-w-60"><Keypad onKey={(key) => run(() => phone.dtmf(call.id, key))} /></div>}
      {active && panel === "transfer" && (
        <div className="space-y-2">
          <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); run(() => phone.transfer(call.id, { number: target })); }}>
            <input className={input} value={target} onChange={(e) => setTarget(e.target.value)} placeholder="Extension or number" aria-label="Transfer to" required />
            <button className={secondary}>Transfer</button>
          </form>
          {others.map((other) => (
            <button key={other.id} className={secondary} onClick={() => run(() => phone.transfer(call.id, { callId: other.id }))}>
              Connect to {nameFor(data, other.number, other.name)}
            </button>
          ))}
          <p className="text-xs text-slate-500">To speak to someone first, call them from the dialer (this call is held), then use “Connect to”.</p>
        </div>
      )}
    </article>
  );
}
