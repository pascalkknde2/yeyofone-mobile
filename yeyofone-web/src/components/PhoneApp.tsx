"use client";

import Image from "next/image";
import { useEffect, useState, useSyncExternalStore } from "react";
import { OFFLINE, type Phone } from "@/lib/phone";
import { usePhone } from "@/lib/session";
import { useData } from "@/lib/store";
import Analytics from "./Analytics";
import CallPanel from "./CallPanel";
import Chat from "./Chat";
import Contacts from "./Contacts";
import Dialer from "./Dialer";
import Icon, { Avatar, type IconName } from "./icons";
import Monitor from "./Monitor";
import Recents from "./Recents";
import Settings from "./Settings";
import SignIn from "./SignIn";

const NAV: { name: Tab; icon: IconName }[] = [
  { name: "Dialer", icon: "dialer" },
  { name: "Recents", icon: "recents" },
  { name: "Message", icon: "message" },
  { name: "Contacts", icon: "contacts" },
  { name: "Monitor", icon: "monitor" },
  { name: "Analytics", icon: "analytics" },
];
type Tab = "Dialer" | "Recents" | "Message" | "Contacts" | "Monitor" | "Analytics" | "Settings";
const STATUS = { offline: "Offline", connecting: "Connecting…", registered: "Ready", failed: "Not connected" };
const DOT = { offline: "bg-slate-400", connecting: "bg-amber-500", registered: "bg-emerald-500", failed: "bg-red-500" };

export default function PhoneApp() {
  const phone = usePhone();
  return phone ? <Workspace key={phone.id} phone={phone} /> : <SignIn />;
}

function Workspace({ phone }: { phone: Phone }) {
  const { status, error, calls } = useSyncExternalStore(phone.subscribe, phone.getSnapshot, () => OFFLINE);
  const data = useData(phone.id);
  const [tab, setTab] = useState<Tab>("Dialer");
  const [peer, setPeer] = useState("");
  const [problem, setProblem] = useState("");
  const ready = status === "registered";
  const wide = tab === "Monitor" || tab === "Analytics";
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
    void phone.call(number).catch(onError);
  };
  const chat = (number: string) => {
    setPeer(number);
    setTab("Message");
  };

  const item = (name: Tab, icon: IconName) => (
    <button
      key={name}
      onClick={() => setTab(name)}
      aria-current={tab === name ? "page" : undefined}
      className={`flex flex-col items-center gap-1 rounded-full min-w-0 px-1 py-2 text-[11px] lg:w-24 lg:shrink-0 lg:text-sm ${tab === name ? "bg-[#f4f1ed] text-navy lg:py-6" : "text-white/70 hover:text-white lg:py-2"}`}
    >
      <Icon name={icon} />
      {name}
    </button>
  );

  return (
    <div className="flex min-h-dvh flex-col lg:h-dvh lg:flex-row lg:overflow-hidden">
      <nav aria-label="Main" className="fixed inset-x-0 bottom-0 z-10 flex items-center justify-around bg-navy px-1 py-1 lg:static lg:w-36 lg:flex-col lg:justify-start lg:gap-2 lg:overflow-y-auto lg:py-8">
        <Image src="/logo.svg" alt="YeyoFone" width={40} height={38} className="mb-4 hidden lg:block" />
        {NAV.map(({ name, icon }) => item(name, icon))}
        <button
          onClick={() => setTab("Settings")}
          aria-current={tab === "Settings" ? "page" : undefined}
          className={`flex flex-col items-center gap-1 rounded-full min-w-0 px-1 py-2 text-[11px] lg:mt-auto lg:shrink-0 lg:-mb-8 lg:w-24 lg:rounded-b-none lg:pt-12 lg:pb-10 lg:text-sm ${tab === "Settings" ? "bg-[#ecc7e3] text-navy" : "text-white/65 hover:text-white lg:bg-[#ecc7e3]/90 lg:text-navy lg:hover:text-navy"}`}
        >
          <Icon name="settings" />
          <span className="lg:sr-only">Settings</span>
        </button>
      </nav>

      <div className="flex min-w-0 flex-1 flex-col pb-20 lg:grid lg:grid-cols-[24rem_1fr] lg:grid-rows-[auto_1fr] lg:pb-0">
        <header className={`space-y-4 p-4 lg:row-start-1 lg:max-h-[70dvh] lg:overflow-y-auto lg:pt-10 ${wide ? "lg:col-span-2 lg:col-start-1 lg:px-10" : "lg:col-start-2 lg:px-12"}`}>
          <div className="flex items-center gap-3">
            <h1 className="mr-auto text-3xl font-extrabold tracking-tight text-navy">{tab}</h1>
            <div className="text-right">
              <p className="text-sm text-slate-500">
                Welcome! <span className="font-medium text-slate-900">{phone.account.extension}</span>
              </p>
              <p className="flex items-center justify-end gap-2 text-xs text-slate-500" role="status">
                <span className={`size-2 rounded-full ${DOT[status]}`} />
                {phone.account.extension} · {STATUS[status]}
              </p>
            </div>
            <Avatar label={phone.account.extension} />
          </div>
          {(error || problem) && (
            <p role="alert" className="rounded-2xl bg-red-50 p-3 text-sm text-red-700">{problem || error}</p>
          )}
          {calls.length > 0 && <CallPanel phone={phone} calls={calls} data={data} onError={onError} />}
        </header>

        {tab === "Dialer" && <Dialer data={data} ready={ready} onCall={call} />}
        {tab === "Recents" && <Recents account={phone.id} data={data} ready={ready} onCall={call} onChat={chat} />}
        {tab === "Contacts" && <Contacts account={phone.id} data={data} ready={ready} onCall={call} onChat={chat} />}
        {tab === "Message" && <Chat phone={phone} data={data} ready={ready} peer={peer} onPeer={setPeer} />}
        {tab === "Monitor" && <Monitor data={data} calls={calls} status={STATUS[status]} ready={ready} onCall={call} />}
        {tab === "Analytics" && <Analytics data={data} />}
        {tab === "Settings" && <Settings phone={phone} status={STATUS[status]} />}
      </div>
    </div>
  );
}
