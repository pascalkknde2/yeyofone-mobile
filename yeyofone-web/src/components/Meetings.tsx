"use client";

import type { Track } from "livekit-client";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { meetingLink, roomFromLink } from "@/lib/meeting";
import * as meeting from "@/lib/meetingSession";
import { setPref, usePref } from "@/lib/prefs";
import { Avatar } from "./icons";
import { card, input, primary, secondary, widePane } from "./ui";

export default function Meetings({ domain }: { domain: string }) {
  const state = meeting.useMeeting();
  return (
    <main className={widePane}>
      {state.error && <p role="alert" className="rounded-2xl bg-red-50 p-3 text-sm text-red-700">{state.error}</p>}
      {state.state === "in" ? <InRoom state={state} domain={domain} /> : <Setup joining={state.state === "joining"} />}
    </main>
  );
}

function Setup({ joining }: { joining: boolean }) {
  const name = usePref("meetingName");
  const [key, setKey] = useState(meeting.rememberedKey);
  const [room, setRoom] = useState("");
  const [mic, setMic] = useState(true);
  const [camera, setCamera] = useState(false);
  const [problem, setProblem] = useState("");

  function submit(event: FormEvent) {
    event.preventDefault();
    const target = roomFromLink(room);
    if (!target) return setProblem("Enter a room name or paste an invitation link.");
    setProblem("");
    meeting.rememberKey(key.trim());
    void meeting.join({ key: key.trim(), room: target, name, mic, camera });
  }
  const check = (label: string, checked: boolean, onChange: (on: boolean) => void) => (
    <label className="flex items-center gap-2 font-medium">
      <input type="checkbox" className="size-5 accent-navy" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      {label}
    </label>
  );

  return (
    <form onSubmit={submit} className={`${card} max-w-xl space-y-4 rounded-[2.5rem] p-6`}>
      <p className="text-slate-500">Everyone on your phone system who enters the same room name meets there.</p>
      <label className="block space-y-1 font-medium">
        Room name or invitation link
        <input className={input} value={room} onChange={(e) => setRoom(e.target.value)} aria-label="Room" required />
      </label>
      <label className="block space-y-1 font-medium">
        Your name in the meeting (optional)
        <input className={input} value={name} onChange={(e) => setPref("meetingName", e.target.value)} aria-label="Your name" maxLength={60} autoComplete="name" />
      </label>
      <label className="block space-y-1 font-medium">
        Phone system API key
        <input className={input} type="password" value={key} onChange={(e) => setKey(e.target.value)} aria-label="API key" autoComplete="off" required />
        <span className="block text-sm font-normal text-slate-500">
          The key from your user in the phone system’s admin page, as in the other YeyoFone apps. It is not saved, so you enter it again after a reload.
        </span>
      </label>
      <div className="flex gap-6">
        {check("Microphone on", mic, setMic)}
        {check("Camera on", camera, setCamera)}
      </div>
      {problem && <p role="alert" className="text-sm text-red-700">{problem}</p>}
      <button className={primary} disabled={joining}>{joining ? "Joining…" : "Join meeting"}</button>
    </form>
  );
}

function InRoom({ state, domain }: { state: meeting.Meeting; domain: string }) {
  const [draft, setDraft] = useState("");
  const [copied, setCopied] = useState(false);
  const shared = state.people.find((p) => p.screen && !p.me) ?? state.people.find((p) => p.screen);
  const hand = state.people.some((p) => p.me && p.hand);
  const canShare = typeof navigator !== "undefined" && !!navigator.mediaDevices?.getDisplayMedia;
  const toggle = (on: boolean) => (on ? "rounded-full bg-navy px-4 py-2 text-sm font-medium text-white" : secondary);

  async function invite() {
    try {
      await navigator.clipboard.writeText(meetingLink(domain, state.room));
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  }

  return (
    <>
      <div className="flex flex-wrap items-center gap-3">
        <h2 className="mr-auto text-2xl font-extrabold text-navy">Room: {state.room}</h2>
        <span className="text-sm text-slate-500">{state.people.length} here</span>
        <button className={secondary} onClick={() => void invite()}>{copied ? "Link copied" : "Copy invite link"}</button>
      </div>
      {state.recording && <p role="status" className="rounded-2xl bg-red-600 p-3 text-sm font-bold text-white">This meeting is being recorded.</p>}
      {state.paused && <p role="status" className="rounded-2xl bg-amber-100 p-3 text-sm">Your meeting microphone and sound are off while you’re on a phone call.</p>}
      {state.blocked && <button className={primary} onClick={() => void meeting.enableSound()}>Turn sound on</button>}

      <div className="flex flex-wrap gap-2">
        <button className={toggle(state.mic)} aria-pressed={state.mic} disabled={state.paused} onClick={() => void meeting.toggleMic()}>{state.mic ? "Mic on" : "Mic off"}</button>
        <button className={toggle(state.camera)} aria-pressed={state.camera} onClick={() => void meeting.toggleCamera()}>{state.camera ? "Camera on" : "Camera off"}</button>
        {canShare && <button className={toggle(state.sharing)} aria-pressed={state.sharing} onClick={() => void meeting.toggleShare()}>{state.sharing ? "Stop sharing" : "Share screen"}</button>}
        <button className={toggle(hand)} aria-pressed={hand} onClick={meeting.toggleHand}>{hand ? "Lower hand" : "Raise hand"}</button>
        <button className="rounded-full bg-red-600 px-5 py-2 text-sm font-medium text-white" onClick={meeting.leave}>Leave</button>
      </div>

      {shared?.screen && (
        <figure className="overflow-hidden rounded-3xl bg-slate-900">
          <Video track={shared.screen} className="max-h-[60dvh] w-full object-contain" />
          <figcaption className="px-4 py-2 text-sm text-white">{shared.me ? "You are sharing your screen" : `${shared.name}’s screen`}</figcaption>
        </figure>
      )}
      <ul aria-label="People" className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
        {state.people.map((p) => (
          <li key={p.id} className={`relative flex aspect-video items-center justify-center overflow-hidden rounded-3xl bg-slate-800 ${p.speaking ? "ring-4 ring-emerald-500" : ""}`}>
            {p.camera ? <Video track={p.camera} className={`size-full object-cover ${p.me ? "-scale-x-100" : ""}`} /> : <Avatar label={p.name} className="size-20 text-3xl" />}
            <span className="absolute inset-x-2 bottom-2 flex gap-2 text-xs text-white">
              <span className="truncate rounded-full bg-black/60 px-3 py-1">{p.me ? `${p.name} (you)` : p.name}</span>
              {p.muted && <span className="rounded-full bg-black/60 px-3 py-1">Muted</span>}
              {p.hand && <span className="rounded-full bg-amber-400 px-3 py-1 font-bold text-slate-900">✋ Hand up</span>}
            </span>
          </li>
        ))}
      </ul>

      <section className={`${card} max-w-2xl space-y-3 p-4`}>
        <h3 className="font-extrabold text-navy">Meeting chat</h3>
        <ul className="max-h-60 space-y-1 overflow-y-auto text-sm" aria-live="polite">
          {state.messages.map((m) => (
            <li key={m.id} className="break-words">
              <span className={`font-bold ${m.mine ? "text-slate-500" : "text-navy"}`}>{m.from}:</span> {m.text}
            </li>
          ))}
        </ul>
        <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); void meeting.sendChat(draft); setDraft(""); }}>
          <input className={input} value={draft} onChange={(e) => setDraft(e.target.value)} placeholder="Message everyone" aria-label="Meeting message" maxLength={500} />
          <button className={secondary} disabled={!draft.trim()}>Send</button>
        </form>
      </section>
    </>
  );
}

function Video({ track, className }: { track: Track; className: string }) {
  const ref = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    const element = ref.current;
    if (!element) return;
    track.attach(element);
    return () => void track.detach(element);
  }, [track]);
  return <video ref={ref} className={className} autoPlay playsInline muted />;
}
