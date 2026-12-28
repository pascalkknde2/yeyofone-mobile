"use client";

import { useState, type FormEvent } from "react";
import { cleanNumber } from "@/lib/phone";
import { updateData, type Data } from "@/lib/store";
import { card, input, primary, secondary } from "./ui";

export default function Contacts({ account, data, ready, onCall, onChat }: { account: string; data: Data; ready: boolean; onCall: (n: string) => void; onChat: (n: string) => void }) {
  const [name, setName] = useState("");
  const [number, setNumber] = useState("");
  const [query, setQuery] = useState("");
  const shown = data.contacts.filter((c) => `${c.name} ${c.number}`.toLowerCase().includes(query.toLowerCase()));

  function add(event: FormEvent) {
    event.preventDefault();
    const clean = cleanNumber(number);
    if (!clean || !name.trim()) return;
    updateData(account, (d) => ({
      ...d,
      contacts: [...d.contacts.filter((c) => c.number !== clean), { id: clean, name: name.trim(), number: clean }].sort((a, b) => a.name.localeCompare(b.name)),
    }));
    setName("");
    setNumber("");
  }

  return (
    <div className="space-y-4">
      <form onSubmit={add} className="flex flex-col gap-2 sm:flex-row">
        <input className={input} value={name} onChange={(e) => setName(e.target.value)} placeholder="Name" aria-label="Name" required />
        <input className={input} value={number} onChange={(e) => setNumber(e.target.value)} placeholder="Number" aria-label="Number" required />
        <button className={primary}>Save</button>
      </form>
      {data.contacts.length > 0 && <input className={input} value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search contacts" aria-label="Search contacts" />}
      {shown.length === 0 ? (
        <p className="text-slate-500">{data.contacts.length ? "No matches." : "No contacts yet."}</p>
      ) : (
        <ul className={`${card} divide-y divide-slate-200 dark:divide-slate-800`}>
          {shown.map((contact) => (
            <li key={contact.id} className="flex flex-wrap items-center gap-2 p-3">
              <div className="min-w-0 flex-1">
                <p className="truncate font-medium">{contact.name}</p>
                <p className="text-xs text-slate-500">{contact.number}</p>
              </div>
              <button className={secondary} disabled={!ready} onClick={() => onCall(contact.number)}>Call</button>
              <button className={secondary} onClick={() => onChat(contact.number)}>Chat</button>
              <button className={secondary} onClick={() => updateData(account, (d) => ({ ...d, contacts: d.contacts.filter((c) => c.id !== contact.id) }))}>Delete</button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
