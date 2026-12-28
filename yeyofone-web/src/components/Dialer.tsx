"use client";

import { useState } from "react";
import Keypad from "./Keypad";
import { card, input, primary } from "./ui";

export default function Dialer({ ready, onCall }: { ready: boolean; onCall: (number: string) => void }) {
  const [number, setNumber] = useState("");
  return (
    <form className={`${card} mx-auto w-full max-w-xs space-y-3 p-4`} onSubmit={(e) => { e.preventDefault(); if (number) { onCall(number); setNumber(""); } }}>
      <input className={`${input} text-center text-2xl`} value={number} onChange={(e) => setNumber(e.target.value)} inputMode="tel" placeholder="Number" aria-label="Number to call" />
      <Keypad onKey={(key) => setNumber((n) => n + key)} />
      <div className="flex gap-2">
        <button className={`${primary} flex-1`} disabled={!ready || !number}>Call</button>
        <button type="button" className="rounded-lg px-4 text-slate-500" onClick={() => setNumber((n) => n.slice(0, -1))} aria-label="Delete last digit">⌫</button>
      </div>
    </form>
  );
}
