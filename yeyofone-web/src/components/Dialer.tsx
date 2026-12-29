"use client";

import { useState } from "react";
import type { Data } from "@/lib/store";
import { Avatar } from "./icons";
import Keypad from "./Keypad";
import { detailPane, heading, input, listPane, primary, secondary } from "./ui";

export default function Dialer({ data, ready, onCall }: { data: Data; ready: boolean; onCall: (number: string) => void }) {
  const [number, setNumber] = useState("");
  return (
    <>
      <aside className={listPane}>
        <form className="mx-auto w-full max-w-xs space-y-4" onSubmit={(e) => { e.preventDefault(); if (number) { onCall(number); setNumber(""); } }}>
          <input className={`${input} text-center text-2xl font-bold text-navy`} value={number} onChange={(e) => setNumber(e.target.value)} inputMode="tel" placeholder="Number" aria-label="Number to call" />
          <Keypad onKey={(key) => setNumber((n) => n + key)} />
          <div className="flex gap-2">
            <button className={`${primary} flex-1 !bg-[#2a9d55]`} disabled={!ready || !number}>Call</button>
            <button type="button" className="px-4 text-slate-500" onClick={() => setNumber((n) => n.slice(0, -1))} aria-label="Delete last digit">⌫</button>
          </div>
        </form>
      </aside>
      <main className={detailPane}>
        <h2 className={heading}>Quick dial</h2>
        {data.contacts.length === 0 ? (
          <p className="text-slate-500">Contacts you save appear here.</p>
        ) : (
          <ul className="grid gap-3 sm:grid-cols-2">
            {data.contacts.map((c) => (
              <li key={c.id} className="flex items-center gap-3 rounded-3xl bg-panel p-3">
                <Avatar label={c.name} />
                <div className="min-w-0 flex-1">
                  <p className="truncate font-bold text-navy">{c.name}</p>
                  <p className="text-sm text-slate-500">{c.number}</p>
                </div>
                <button className={secondary} disabled={!ready} onClick={() => onCall(c.number)} aria-label={`Call ${c.name}`}>Dial</button>
              </li>
            ))}
          </ul>
        )}
      </main>
    </>
  );
}
