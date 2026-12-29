"use client";

import { useState, type FormEvent } from "react";
import { cleanNumber } from "@/lib/phone";
import { updateData, type Data } from "@/lib/store";
import { Avatar } from "./icons";
import { detailPane, heading, input, listPane, primary, rowClass, secondary } from "./ui";

export default function Contacts({ account, data, ready, onCall, onChat }: { account: string; data: Data; ready: boolean; onCall: (n: string) => void; onChat: (n: string) => void }) {
  const [name, setName] = useState("");
  const [number, setNumber] = useState("");
  const [query, setQuery] = useState("");
  const [picked, setPicked] = useState("");
  const shown = data.contacts.filter((c) => `${c.name} ${c.number}`.toLowerCase().includes(query.toLowerCase()));
  const contact = data.contacts.find((c) => c.id === picked);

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
    setPicked(clean);
  }

  return (
    <>
      <aside className={`${listPane} space-y-3`}>
        <input className={input} value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Search contacts" aria-label="Search contacts" />
        {shown.length === 0 && <p className="px-4 text-slate-500">{data.contacts.length ? "No matches." : "No contacts yet."}</p>}
        <ul className="space-y-1">
          {shown.map((c) => (
            <li key={c.id}>
              <button className={rowClass(c.id === picked)} onClick={() => setPicked(c.id)} aria-current={c.id === picked || undefined}>
                <Avatar label={c.name} className="size-10" />
                <span className="min-w-0">
                  <span className="block truncate font-extrabold text-navy">{c.name}</span>
                  <span className="block text-sm text-slate-500">{c.number}</span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      </aside>
      <main className={detailPane}>
        {contact && (
          <div className="flex flex-wrap items-center gap-4 rounded-[2.5rem] bg-panel p-6">
            <Avatar label={contact.name} className="size-20 text-3xl" />
            <div className="min-w-0 flex-1">
              <p className="truncate text-3xl font-extrabold text-navy">{contact.name}</p>
              <p className="text-slate-500">{contact.number}</p>
            </div>
            <button className={`${primary} !bg-[#2a9d55]`} disabled={!ready} onClick={() => onCall(contact.number)}>Call</button>
            <button className={secondary} onClick={() => onChat(contact.number)}>Chat</button>
            <button className={secondary} onClick={() => updateData(account, (d) => ({ ...d, contacts: d.contacts.filter((c) => c.id !== contact.id) }))}>Delete</button>
          </div>
        )}
        <h2 className={heading}>Add a contact</h2>
        <form onSubmit={add} className="flex max-w-xl flex-col gap-2 sm:flex-row">
          <input className={input} value={name} onChange={(e) => setName(e.target.value)} placeholder="Name" aria-label="Name" required />
          <input className={input} value={number} onChange={(e) => setNumber(e.target.value)} placeholder="Number" aria-label="Number" required />
          <button className={primary}>Save</button>
        </form>
      </main>
    </>
  );
}
