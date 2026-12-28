"use client";

import Image from "next/image";
import { useEffect, useState, useSyncExternalStore } from "react";
import { OFFLINE, type Phone } from "@/lib/phone";
import { signOut, usePhone } from "@/lib/session";
import { useData } from "@/lib/store";
import CallPanel from "./CallPanel";
import Chat from "./Chat";
import Contacts from "./Contacts";
import Dialer from "./Dialer";
import History from "./History";
import SignIn from "./SignIn";
import { secondary } from "./ui";

const TABS = ["Phone", "History", "Contacts", "Chat"] as const;
type Tab = (typeof TABS)[number];
const STATUS = { offline: "Offline", connecting: "Connecting…", registered: "Ready", failed: "Not connected" };
const DOT = { offline: "bg-slate-400", connecting: "bg-amber-500", registered: "bg-emerald-500", failed: "bg-red-500" };

export default function PhoneApp() {
  const phone = usePhone();
  return phone ? <Workspace key={phone.id} phone={phone} /> : <SignIn />;
}

function Workspace({ phone }: { phone: Phone }) {
  const { status, error, calls } = useSyncExternalStore(phone.subscribe, phone.getSnapshot, () => OFFLINE);
  const data = useData(phone.id);
  const [tab, setTab] = useState<Tab>("Phone");
  const [peer, setPeer] = useState("");
  const [problem, setProblem] = useState("");
  const ready = status === "registered";
  const incoming = calls.find((c) => c.direction === "incoming" && c.state === "ringing");

  useEffect(() => {
    document.title = incoming ? `Incoming call: ${incoming.number}` : "YeyoFone";
  }, [incoming]);

  useEffect(() => {
    if (!calls.length) return;
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [calls.length]);

  const onError = (e: unknown) => {
    const name = e instanceof Error ? e.name : "";
    setProblem(
      name === "NotAllowedError" ? "Allow this site to use your microphone, then try again."
        : name === "NotFoundError" ? "No microphone was found."
          : e instanceof Error ? e.message : "That did not work.",
    );
  };
  const call = (number: string) => {
    setProblem("");
    setTab("Phone");
    void phone.call(number).catch(onError);
  };

  return (
    <div className="mx-auto min-h-dvh max-w-4xl p-4">
      <header className="flex flex-wrap items-center gap-3 pb-4">
        <Image src="/logo.svg" alt="" width={32} height={30} />
        <h1 className="text-xl font-semibold">YeyoFone</h1>
        <p className="flex items-center gap-2 text-sm text-slate-500" role="status">
          <span className={`size-2.5 rounded-full ${DOT[status]}`} />
          {phone.account.extension} · {STATUS[status]}
        </p>
        <button className={`${secondary} ml-auto`} onClick={signOut}>Sign out</button>
      </header>
      <nav className="mb-4 flex gap-1 overflow-x-auto border-b border-slate-200 dark:border-slate-800">
        {TABS.map((name) => (
          <button key={name} onClick={() => setTab(name)} aria-current={tab === name ? "page" : undefined} className={`px-4 py-2 font-medium ${tab === name ? "border-b-2 border-sky-600 text-sky-600" : "text-slate-500"}`}>
            {name}
          </button>
        ))}
      </nav>
      {(error || problem) && (
        <p role="alert" className="mb-3 rounded-lg bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-200">{problem || error}</p>
      )}
      <main className="space-y-4">
        {calls.length > 0 && <CallPanel phone={phone} calls={calls} data={data} onError={onError} />}
        {tab === "Phone" && <Dialer ready={ready} onCall={call} />}
        {tab === "History" && <History data={data} ready={ready} onCall={call} />}
        {tab === "Contacts" && <Contacts account={phone.id} data={data} ready={ready} onCall={call} onChat={(n) => { setPeer(n); setTab("Chat"); }} />}
        {tab === "Chat" && <Chat phone={phone} data={data} ready={ready} peer={peer} onPeer={setPeer} />}
      </main>
    </div>
  );
}
