"use client";

import { useState, type FormEvent } from "react";
import { cleanNumber, type Phone } from "@/lib/phone";
import { nameFor, type Data } from "@/lib/store";
import { card, detailPane, input, listPane, primary, rowClass, secondary } from "./ui";

const STATUS = { sending: "Sending…", sent: "Not delivered yet", delivered: "Delivered", failed: "Failed" };

export default function Chat({ phone, data, ready, peer, onPeer }: { phone: Phone; data: Data; ready: boolean; peer: string; onPeer: (p: string) => void }) {
  const [draft, setDraft] = useState("");
  const [other, setOther] = useState("");
  const peers = [...new Set(data.messages.map((m) => m.peer).reverse())];
  const thread = data.messages.filter((m) => m.peer === peer);

  function send(event: FormEvent) {
    event.preventDefault();
    if (!draft.trim()) return;
    void phone.sendText(peer, draft.trim());
    setDraft("");
  }

  return (
    <>
      <aside className={`${listPane} space-y-2`}>
        <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); onPeer(cleanNumber(other)); setOther(""); }}>
          <input className={input} value={other} onChange={(e) => setOther(e.target.value)} placeholder="Extension" aria-label="Extension to message" required />
          <button className={secondary}>Open</button>
        </form>
        {peers.map((p) => (
          <button key={p} onClick={() => onPeer(p)} className={`${rowClass(p === peer)} truncate font-bold text-navy`}>
            {nameFor(data, p)}
          </button>
        ))}
      </aside>
      <main className={detailPane}>
      {peer ? (
        <section className={`${card} flex min-h-80 flex-col`}>
          <h2 className="border-b border-slate-200 p-4 font-extrabold text-navy">{nameFor(data, peer)}</h2>
          <ul className="flex max-h-[55dvh] flex-1 flex-col-reverse gap-2 overflow-y-auto p-3">
            {[...thread].reverse().map((m) => (
              <li key={m.id} className={`max-w-[80%] ${m.mine ? "self-end text-right" : "self-start"}`}>
                <p className={`inline-block rounded-2xl px-3 py-2 text-left break-words whitespace-pre-wrap ${m.mine ? "bg-navy text-white" : "bg-white"}`}>{m.body}</p>
                <p className="text-xs text-slate-500">
                  {new Date(m.at).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}
                  {m.status && ` · ${STATUS[m.status]}`}
                </p>
              </li>
            ))}
          </ul>
          <form onSubmit={send} className="flex gap-2 border-t border-slate-200 p-3">
            <input className={input} value={draft} onChange={(e) => setDraft(e.target.value)} placeholder="Message" aria-label="Message" maxLength={1000} />
            <button className={primary} disabled={!ready || !draft.trim()}>Send</button>
          </form>
        </section>
      ) : (
        <p className="text-slate-500">Choose a conversation or enter an extension. Messages are kept in this browser only.</p>
      )}
      </main>
    </>
  );
}
