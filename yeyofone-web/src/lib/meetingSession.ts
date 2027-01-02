"use client";

import { Room, RoomEvent, Track, type Participant } from "livekit-client";
import { useSyncExternalStore } from "react";
import { baseName, CHAT_MAX, deviceId, NAME_MAX, received } from "./meeting";

export type Person = {
  id: string;
  name: string;
  me: boolean;
  speaking: boolean;
  muted: boolean;
  hand: boolean;
  camera: Track | null;
  screen: Track | null;
};

export type Message = { id: number; from: string; text: string; mine: boolean };

export type Meeting = {
  state: "out" | "joining" | "in";
  room: string;
  error: string;
  people: Person[];
  messages: Message[];
  mic: boolean;
  camera: boolean;
  sharing: boolean;
  /** Microphone and sound are off because a phone call is on. */
  paused: boolean;
  recording: boolean;
  /** The browser is holding sound back until the person clicks. */
  blocked: boolean;
};

const OUT: Meeting = { state: "out", room: "", error: "", people: [], messages: [], mic: false, camera: false, sharing: false, paused: false, recording: false, blocked: false };

// The meeting lives here, not in a component, so it carries on while other pages are open.
let snapshot = OUT;
let current: Room | null = null;
let myName = "";
let micBeforePause = false;
const names = new Map<string, string>();
const hands = new Set<string>();
const recorders = new Set<string>();
const heard = new Set<string>();
const sounds = new Map<Track, HTMLMediaElement>();
const listeners = new Set<() => void>();

function set(change: Partial<Meeting>) {
  snapshot = { ...snapshot, ...change };
  listeners.forEach((listener) => listener());
}

function person(participant: Participant, room: Room): Person {
  const me = participant === room.localParticipant;
  const track = (source: Track.Source) => {
    const publication = participant.getTrackPublication(source);
    return publication && !publication.isMuted ? (publication.track ?? null) : null;
  };
  return {
    id: participant.identity,
    name: me ? myName || baseName(participant.name ?? "") : names.get(participant.identity) || baseName(participant.name ?? "") || "Guest",
    me,
    speaking: participant.isSpeaking,
    muted: !participant.isMicrophoneEnabled,
    hand: hands.has(participant.identity),
    camera: track(Track.Source.Camera),
    screen: track(Track.Source.ScreenShare),
  };
}

function refresh() {
  const room = current;
  if (!room || snapshot.state !== "in") return;
  const me = room.localParticipant;
  set({
    people: [me, ...room.remoteParticipants.values()].map((p) => person(p, room)),
    mic: me.isMicrophoneEnabled,
    camera: me.isCameraEnabled,
    sharing: me.isScreenShareEnabled,
    recording: recorders.size > 0,
    blocked: !room.canPlaybackAudio,
  });
}

function send(topic: "name" | "hand" | "chat", text: string) {
  return current?.localParticipant.publishData(new TextEncoder().encode(text), { reliable: true, topic });
}
const quietly = (work: Promise<unknown> | undefined) => void work?.catch(() => {});

/** Tells people what they would otherwise miss by joining late. */
function introduce() {
  if (myName) quietly(send("name", myName));
  if (current && hands.has(current.localParticipant.identity)) quietly(send("hand", "1"));
}

function forget() {
  current = null;
  for (const element of sounds.values()) element.remove();
  sounds.clear();
  [names, hands, recorders, heard].forEach((all) => all.clear());
}

export async function join(options: { key: string; room: string; name: string; mic: boolean; camera: boolean }) {
  if (snapshot.state !== "out") return;
  const name = options.room.trim().toLowerCase();
  set({ ...OUT, state: "joining", room: name });
  const room = new Room({ adaptiveStream: true, dynacast: true });
  current = room;
  myName = Array.from(options.name.trim()).slice(0, NAME_MAX).join("");

  for (const event of [
    RoomEvent.ActiveSpeakersChanged,
    RoomEvent.TrackMuted,
    RoomEvent.TrackUnmuted,
    RoomEvent.LocalTrackPublished,
    RoomEvent.LocalTrackUnpublished,
    RoomEvent.AudioPlaybackStatusChanged,
  ] as const)
    room.on(event, refresh);
  room.on(RoomEvent.TrackSubscribed, (track) => {
    if (track.kind === Track.Kind.Audio) {
      const element = track.attach();
      element.muted = snapshot.paused;
      sounds.set(track, element);
    }
    refresh();
  });
  room.on(RoomEvent.TrackUnsubscribed, (track) => {
    track.detach();
    sounds.get(track)?.remove();
    sounds.delete(track);
    refresh();
  });
  room.on(RoomEvent.ParticipantConnected, () => {
    introduce();
    refresh();
  });
  room.on(RoomEvent.ParticipantDisconnected, (who) => {
    names.delete(who.identity);
    hands.delete(who.identity);
    recorders.delete(who.identity);
    refresh();
  });
  room.on(RoomEvent.DataReceived, (payload, from, _kind, topic) => {
    if (!from) return;
    const text = received(payload, topic === "chat" ? CHAT_MAX : NAME_MAX);
    if (!text) return;
    if (topic === "name") {
      names.set(from.identity, baseName(text));
      // Their name shows they are listening, so answer with ours once.
      if (!heard.has(from.identity)) {
        heard.add(from.identity);
        introduce();
      }
    } else if (topic === "hand" || topic === "rec") {
      const all = topic === "hand" ? hands : recorders;
      if (text === "1") all.add(from.identity);
      else all.delete(from.identity);
    } else if (topic === "chat") {
      const sender = names.get(from.identity) || baseName(from.name ?? "") || "Guest";
      set({ messages: [...snapshot.messages, { id: Date.now() + Math.random(), from: sender, text, mine: false }].slice(-200) });
    }
    refresh();
  });
  room.on(RoomEvent.Disconnected, () => {
    if (current !== room) return;
    forget();
    set({ ...OUT, error: "You were disconnected from the meeting." });
  });

  try {
    const response = await fetch("/api/meeting-pass", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ key: options.key, room: name, device: deviceId() }),
    });
    const pass = (await response.json()) as { url?: string; token?: string; error?: string };
    if (!response.ok || !pass.url || !pass.token) throw new Error(pass.error);
    if (current !== room) return;
    await room.connect(pass.url, pass.token);
    if (current !== room) return void room.disconnect();
  } catch (reason) {
    if (current !== room) return;
    forget();
    quietly(room.disconnect());
    set({ ...OUT, error: (reason instanceof Error && reason.message) || "Couldn’t join the meeting." });
    return;
  }
  set({ state: "in" });
  introduce();
  // Join even without a camera or microphone, and say so.
  try {
    if (options.mic) {
      if (snapshot.paused) micBeforePause = true;
      else await room.localParticipant.setMicrophoneEnabled(true);
    }
    if (options.camera) await room.localParticipant.setCameraEnabled(true);
  } catch {
    set({ error: "Allow this site to use your camera and microphone to be seen and heard." });
  }
  refresh();
}

export function leave() {
  const room = current;
  forget();
  set(OUT);
  quietly(room?.disconnect());
}

async function change(work: () => Promise<unknown> | undefined, problem: string) {
  set({ error: "" });
  try {
    await work();
  } catch {
    set({ error: problem });
  }
  refresh();
}
export const toggleMic = () => change(() => current?.localParticipant.setMicrophoneEnabled(!snapshot.mic), "Couldn’t use the microphone.");
export const toggleCamera = () => change(() => current?.localParticipant.setCameraEnabled(!snapshot.camera), "Couldn’t use the camera.");
export const toggleShare = () => change(() => current?.localParticipant.setScreenShareEnabled(!snapshot.sharing), "Couldn’t share your screen.");
export const enableSound = () => change(() => current?.startAudio(), "Couldn’t turn the sound on.");

export function toggleHand() {
  const id = current?.localParticipant.identity;
  if (!id) return;
  const up = !hands.has(id);
  if (up) hands.add(id);
  else hands.delete(id);
  quietly(send("hand", up ? "1" : "0"));
  refresh();
}

export async function sendChat(raw: string) {
  const text = Array.from(raw.trim()).slice(0, CHAT_MAX).join("");
  if (!text) return;
  await change(async () => {
    await send("chat", text);
    set({ messages: [...snapshot.messages, { id: Date.now() + Math.random(), from: "You", text, mine: true }].slice(-200) });
  }, "Your message wasn’t sent.");
}

/** A phone call comes first: the meeting goes quiet, both ways, until the call ends or is held. */
export function pauseForCall(paused: boolean) {
  if (paused === snapshot.paused) return;
  set({ paused });
  for (const element of sounds.values()) element.muted = paused;
  const me = current?.localParticipant;
  if (!me || snapshot.state !== "in") return;
  if (paused) micBeforePause = me.isMicrophoneEnabled;
  if (paused ? micBeforePause : micBeforePause && !me.isMicrophoneEnabled) {
    void change(() => me.setMicrophoneEnabled(!paused), "Couldn’t change the microphone.");
  }
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
export const useMeeting = () => useSyncExternalStore(subscribe, () => snapshot, () => OUT);

// Like the sign-in password, the API key is never written to browser storage.
let apiKey = "";
export const rememberedKey = () => apiKey;
export const rememberKey = (key: string) => void (apiKey = key);

export function endMeetingSession() {
  apiKey = "";
  leave();
}
