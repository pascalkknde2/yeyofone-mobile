"use client";

import Image from "next/image";
import { useEffect, useState, useSyncExternalStore } from "react";
import { pauseForCall, useMeeting } from "@/lib/meetingSession";
import { OFFLINE, type Phone } from "@/lib/phone";
import { setPref, usePref } from "@/lib/prefs";
import { usePhone } from "@/lib/session";
import { isMissed } from "@/lib/stats";
import { updateData, useData } from "@/lib/store";
import Analytics from "./Analytics";
import CallPanel from "./CallPanel";
import Chat from "./Chat";
import Contacts from "./Contacts";
import Dialer from "./Dialer";
import Icon, { Avatar, type IconName } from "./icons";
import Inbox from "./Inbox";
import Meetings from "./Meetings";
import Monitor from "./Monitor";
import Recents from "./Recents";
import Settings from "./Settings";
import SignIn from "./SignIn";

const NAV: { name: Tab; icon: IconName }[] = [
  { name: "Dialer", icon: "dialer" },
  { name: "Recents", icon: "recents" },
  { name: "Message", icon: "message" },
  { name: "Inbox", icon: "inbox" },
  { name: "Meet", icon: "meet" },
  { name: "Contacts", icon: "contacts" },
  { name: "Monitor", icon: "monitor" },
  { name: "Analytics", icon: "analytics" },
];
type Tab = "Dialer" | "Recents" | "Message" | "Inbox" | "Meet" | "Contacts" | "Monitor" | "Analytics" | "Settings";
const STATUS = { offline: "Offline", connecting: "Connecting…", registered: "Ready", failed: "Not connected" };
const DOT = { offline: "bg-slate-400", connecting: "bg-amber-500", registered: "bg-emerald-500", failed: "bg-red-500" };

export default function PhoneApp() {
  const phone = usePhone();
  return phone ? <Workspace key={phone.id} phone={phone} /> : <SignIn />;
}

function Workspace({ phone }: { phone: Phone }) {
  const { status, error, calls, voicemail } = useSyncExternalStore(phone.subscribe, phone.getSnapshot, () => OFFLINE);
  const data = useData(phone.id);
  const [tab, setTab] = useState<Tab>("Dialer");
  const [peer, setPeer] = useState("");
  const [problem, setProblem] = useState("");
  const ready = status === "registered";
  const dnd = usePref("dnd") === "on";
  const voicemailNumber = usePref("voicemail");
  const unread: Partial<Record<Tab, number>> = {
    Recents: data.history.filter((e) => isMissed(e) && e.startedAt > data.seenCalls).length,
    Message: data.messages.filter((m) => !m.mine && m.at > data.seenMessages).length,
    Inbox: voicemail?.fresh ?? 0,
  };
  const wide = tab === "Monitor" || tab === "Analytics" || tab === "Meet";
  const meeting = useMeeting();
  // Dialling or talking on the phone; a call that is only ringing in, or on hold, does not count.
  const onPhone = calls.some((c) => (c.state === "active" ? !c.held : c.direction === "outgoing"));
  const incoming = calls.find((c) => c.direction === "incoming" && c.state === "ringing");

  useEffect(() => {
    document.title = incoming ? `Incoming call: ${incoming.number}` : "YeyoFone";
  }, [incoming]);

  // Looking at a page clears its badge, including for what arrives while it is open.
  useEffect(() => {
    if (tab === "Recents" && unread.Recents) updateData(phone.id, (d) => ({ ...d, seenCalls: Date.now() }));
    if (tab === "Message" && unread.Message) updateData(phone.id, (d) => ({ ...d, seenMessages: Date.now() }));
  }, [tab, unread.Recents, unread.Message, phone.id]);

  useEffect(() => {
    pauseForCall(onPhone);
  }, [onPhone, meeting.state]);

  useEffect(() => {
    if (!calls.length && meeting.state !== "in") return;
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => window.removeEventListener("beforeunload", warn);
  }, [calls.length, meeting.state]);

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
      aria-label={unread[name] ? `${name}, ${unread[name]} new` : name}
      className={`relative flex shrink-0 grow flex-col items-center gap-1 rounded-full min-w-14 px-1 lg:grow-0 py-2 text-[11px] lg:w-24 lg:shrink-0 lg:text-sm ${tab === name ? "bg-[#f4f1ed] text-navy lg:py-6" : "text-white/70 hover:text-white lg:py-2"}`}
    >
      <Icon name={icon} />
      {name}
      {!!unread[name] && tab !== name && (
        <span aria-hidden="true" className="absolute top-0.5 right-0 min-w-5 rounded-full bg-red-500 px-1 text-[11px] leading-5 font-bold text-white lg:right-4">{unread[name]}</span>
      )}
    </button>
  );

  return (
    <div className="flex min-h-dvh flex-col lg:h-dvh lg:flex-row lg:overflow-hidden">
      <nav aria-label="Main" className="fixed inset-x-0 bottom-0 z-10 flex items-center justify-around bg-navy px-1 py-1 max-lg:overflow-x-auto lg:static lg:w-36 lg:flex-col lg:justify-start lg:gap-2 lg:overflow-y-auto lg:py-8">
        <Image src="/logo.svg" alt="YeyoFone" width={40} height={38} className="mb-4 hidden lg:block" />
        {NAV.map(({ name, icon }) => item(name, icon))}
        <button
          onClick={() => setTab("Settings")}
          aria-current={tab === "Settings" ? "page" : undefined}
          className={`flex min-w-14 grow flex-col items-center gap-1 rounded-full px-1 py-2 text-[11px] lg:min-w-0 lg:grow-0 lg:mt-auto lg:shrink-0 lg:-mb-8 lg:w-24 lg:rounded-b-none lg:pt-12 lg:pb-10 lg:text-sm ${tab === "Settings" ? "bg-[#ecc7e3] text-navy" : "text-white/65 hover:text-white lg:bg-[#ecc7e3]/90 lg:text-navy lg:hover:text-navy"}`}
        >
          <Icon name="settings" />
          <span className="lg:sr-only">Settings</span>
        </button>
      </nav>

      <div className="flex min-w-0 flex-1 flex-col pb-20 lg:grid lg:grid-cols-[24rem_1fr] lg:grid-rows-[auto_1fr] lg:pb-0">
        <header className={`space-y-4 p-4 lg:row-start-1 lg:max-h-[70dvh] lg:overflow-y-auto lg:pt-10 ${wide ? "lg:col-span-2 lg:col-start-1 lg:px-10" : "lg:col-start-2 lg:px-12"}`}>
          <div className="flex items-center gap-3">
            <h1 className="mr-auto text-3xl font-extrabold tracking-tight text-navy">{tab}</h1>
            <button
              onClick={() => setPref("dnd", dnd ? "off" : "on")}
              aria-pressed={dnd}
              aria-label="Do not disturb"
              title="Do not disturb"
              className={`rounded-full px-3 py-1.5 text-xs font-bold ${dnd ? "bg-red-600 text-white" : "bg-[#eeeef8] text-navy"}`}
            >
              DND
            </button>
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
          {meeting.state === "in" && tab !== "Meet" && (
            <button className="w-full rounded-2xl bg-navy p-3 text-sm font-medium text-white" onClick={() => setTab("Meet")}>
              You’re in the meeting “{meeting.room}” · Return
            </button>
          )}
          {calls.length > 0 && <CallPanel phone={phone} calls={calls} data={data} onError={onError} />}
        </header>

        {tab === "Dialer" && <Dialer data={data} ready={ready} onCall={call} />}
        {tab === "Recents" && <Recents account={phone.id} data={data} ready={ready} onCall={call} onChat={chat} />}
        {tab === "Inbox" && <Inbox voicemail={voicemail} number={voicemailNumber} ready={ready} onCall={call} />}
        {tab === "Meet" && <Meetings domain={phone.account.domain} />}
        {tab === "Contacts" && <Contacts account={phone.id} data={data} ready={ready} onCall={call} onChat={chat} />}
        {tab === "Message" && <Chat phone={phone} data={data} ready={ready} peer={peer} onPeer={setPeer} />}
        {tab === "Monitor" && <Monitor data={data} calls={calls} status={STATUS[status]} ready={ready} onCall={call} />}
        {tab === "Analytics" && <Analytics data={data} />}
        {tab === "Settings" && <Settings phone={phone} status={STATUS[status]} />}
      </div>
    </div>
  );
}
