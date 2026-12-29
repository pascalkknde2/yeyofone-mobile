"use client";

import { useState, useSyncExternalStore } from "react";
import type { Phone } from "@/lib/phone";
import { ringEnabled, setRingEnabled, watchRing } from "@/lib/prefs";
import { signOut } from "@/lib/session";
import { detailPane, heading, listPane, rowClass, secondary } from "./ui";

/** What each administration page will manage. None is connected to the phone system yet. */
const ADMIN = {
  Users: { about: "People and their extensions.", onPbx: true },
  Teams: { about: "Groups of extensions that ring together.", onPbx: true },
  "All numbers": { about: "Your outside numbers and where each one rings.", onPbx: true },
  IVR: { about: "Menus that answer a call, such as “press 1 for sales”.", onPbx: true },
  "Call queue": { about: "Callers waiting for the next free person.", onPbx: true },
  "Power dialer": { about: "Calling a list of numbers one after another.", onPbx: false },
  "Music on hold": { about: "What callers hear while they wait.", onPbx: true },
  Billing: { about: "Plan, usage and invoices.", onPbx: false },
  "Global settings": { about: "Settings that apply to everyone.", onPbx: true },
};
type Section = "My number" | "My settings" | keyof typeof ADMIN;

export default function Settings({ phone, status }: { phone: Phone; status: string }) {
  const [section, setSection] = useState<Section>("My number");
  const ring = useSyncExternalStore(watchRing, ringEnabled, () => true);
  const { extension, domain, server } = phone.account;

  const item = (name: Section) => (
    <li key={name}>
      <button className={`${rowClass(section === name)} font-bold text-navy`} onClick={() => setSection(name)} aria-current={section === name ? "page" : undefined}>
        {name}
      </button>
    </li>
  );
  const admin = section in ADMIN ? ADMIN[section as keyof typeof ADMIN] : null;

  return (
    <>
      <aside className={`${listPane} space-y-4`}>
        <ul className="space-y-1">
          {item("My number")}
          {item("My settings")}
        </ul>
        <div>
          <h2 className="px-4 pb-2 text-xs font-bold tracking-widest text-slate-400 uppercase">Administration</h2>
          <ul className="space-y-1">{(Object.keys(ADMIN) as Section[]).map(item)}</ul>
        </div>
      </aside>
      <main className={detailPane}>
        <h2 className={heading}>{section}</h2>
        {section === "My number" && (
          <dl className="max-w-xl space-y-4 rounded-[2.5rem] bg-panel p-6">
            {[["Extension", extension], ["Domain", domain], ["Server", server], ["Status", status]].map(([label, value]) => (
              <div key={label}>
                <dt className="text-sm text-slate-500">{label}</dt>
                <dd className="font-bold break-all text-navy">{value}</dd>
              </div>
            ))}
          </dl>
        )}
        {section === "My settings" && (
          <div className="max-w-xl space-y-5 rounded-[2.5rem] bg-panel p-6">
            <label className="flex items-center gap-3 font-medium">
              <input type="checkbox" className="size-5 accent-navy" checked={ring} onChange={(e) => setRingEnabled(e.target.checked)} />
              Play a ring sound for incoming calls
            </label>
            <button className={secondary} onClick={signOut}>Sign out</button>
          </div>
        )}
        {admin && (
          <div className="max-w-xl space-y-3 rounded-[2.5rem] bg-panel p-6">
            <p>{admin.about}</p>
            <p className="font-bold text-navy">Not available in the web app yet.</p>
            {admin.onPbx && (
              <p className="text-sm text-slate-500">
                For now, manage this in your{" "}
                <a className="font-medium text-navy underline" href={`https://${domain}/`} target="_blank" rel="noreferrer">phone system’s admin page</a>.
              </p>
            )}
          </div>
        )}
      </main>
    </>
  );
}
