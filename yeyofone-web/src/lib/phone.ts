"use client";

import { Messager, Session, SessionState, UserAgent, Invitation, Inviter } from "sip.js";
import { SessionManager } from "sip.js/lib/platform/web";
import { stunUrl } from "./config";
import { ringEnabled } from "./prefs";
import { readData, updateData, type ChatMessage } from "./store";

const TEXT_TYPE = "text/plain";
const RECEIPT_TYPE = "application/vnd.yeyofone.receipt";

export type Account = { server: string; domain: string; extension: string; password: string };

export type Call = {
  id: string;
  number: string;
  name: string;
  direction: "incoming" | "outgoing";
  state: "ringing" | "active";
  held: boolean;
  muted: boolean;
  startedAt: number;
  answeredAt: number | null;
};

export type Snapshot = {
  status: "offline" | "connecting" | "registered" | "failed";
  error: string;
  calls: Call[];
};

export const OFFLINE: Snapshot = { status: "offline", error: "", calls: [] };

/** Digits, *, # and + only, or a SIP user name; never a whole address. */
export const cleanNumber = (input: string) => input.replace(/[^\w*#+.-]/g, "");

export class Phone {
  private manager: SessionManager;
  private sessions = new Map<string, { session: Session; call: Call; audio: HTMLAudioElement }>();
  private listeners = new Set<() => void>();
  private snapshot: Snapshot = { status: "connecting", error: "", calls: [] };
  private ringer: { stop: () => void } | null = null;
  readonly id: string;

  constructor(readonly account: Account) {
    this.id = `${account.extension}@${account.domain}`;
    this.manager = new SessionManager(account.server, {
      aor: `sip:${account.extension}@${account.domain}`,
      maxSimultaneousSessions: 4,
      reconnectionAttempts: Number.MAX_SAFE_INTEGER,
      reconnectionDelay: 5,
      media: {
        constraints: { audio: true, video: false },
        remote: (session) => ({ audio: this.sessions.get(session.id)?.audio }),
      },
      userAgentOptions: {
        // Keeps the connection open through web servers that drop quiet ones.
        transportOptions: { server: account.server, keepAliveInterval: 30 },
        authorizationUsername: account.extension,
        authorizationPassword: account.password,
        logLevel: "error",
        sessionDescriptionHandlerFactoryOptions: {
          peerConnectionConfiguration: { iceServers: stunUrl ? [{ urls: stunUrl }] : [] },
        },
      },
      registererOptions: { expires: 300 },
      registererRegisterOptions: {
        requestDelegate: {
          onReject: (response) => {
            const code = response.message.statusCode ?? 0;
            this.set({
              status: "failed",
              error: [401, 403, 404].includes(code)
                ? "The extension or password was not accepted."
                : `The phone system refused the sign-in (${code}).`,
            });
          },
        },
      },
      delegate: {
        onRegistered: () => this.set({ status: "registered", error: "" }),
        onUnregistered: () => {
          if (this.snapshot.status === "registered") this.set({ status: "offline" });
        },
        onServerDisconnect: (error) => {
          if (error) this.set({ status: "connecting", error: "Connection lost. Reconnecting…" });
        },
        onCallCreated: (session) => this.track(session),
        onCallReceived: () => this.ring(),
        onCallAnswered: (session) => this.patch(session.id, { state: "active", answeredAt: Date.now() }),
        onCallHangup: (session) => this.finish(session.id),
        onCallHold: (session, held) => this.patch(session.id, { held }),
      },
    });
    // The manager drops content types, so handle MESSAGE ourselves.
    this.manager.userAgent.delegate!.onMessage = (message) => {
      const request = message.request;
      const from = request.from.uri.user ?? "";
      const type = (request.getHeader("Content-Type") ?? "").toLowerCase();
      void message.accept();
      if (!from || !request.body) return;
      if (type.startsWith(TEXT_TYPE)) this.received(from, request.body);
      else if (type.startsWith(RECEIPT_TYPE)) this.receipt(from, request.body);
    };
  }

  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => void this.listeners.delete(listener);
  };
  getSnapshot = () => this.snapshot;

  private set(change: Partial<Snapshot>) {
    this.snapshot = { ...this.snapshot, ...change };
    this.listeners.forEach((listener) => listener());
  }
  private publish() {
    this.set({ calls: [...this.sessions.values()].map((s) => s.call) });
    this.ring();
  }
  private patch(id: string, change: Partial<Call>) {
    const entry = this.sessions.get(id);
    if (!entry) return;
    entry.call = { ...entry.call, ...change };
    this.publish();
  }

  async start() {
    try {
      await this.manager.connect();
      await this.manager.register();
    } catch {
      this.set({ status: "failed", error: "Could not reach the phone system." });
    }
  }

  async stop() {
    this.ringer?.stop();
    this.ringer = null;
    try {
      for (const { session } of this.sessions.values()) await this.manager.hangup(session);
      if (this.manager.isConnected()) {
        await this.manager.unregister();
        await this.manager.disconnect();
      }
    } catch {
      // Already gone.
    }
  }

  private track(session: Session) {
    const incoming = session instanceof Invitation;
    const identity = (session as Invitation | Inviter).remoteIdentity;
    const audio = new Audio();
    audio.autoplay = true;
    this.sessions.set(session.id, {
      session,
      audio,
      call: {
        id: session.id,
        number: identity.uri.user ?? "unknown",
        name: identity.displayName,
        direction: incoming ? "incoming" : "outgoing",
        state: "ringing",
        held: false,
        muted: false,
        startedAt: Date.now(),
        answeredAt: null,
      },
    });
    this.publish();
  }

  private finish(id: string) {
    const entry = this.sessions.get(id);
    if (!entry) return;
    this.sessions.delete(id);
    entry.audio.srcObject = null;
    const { call } = entry;
    updateData(this.id, (data) => ({
      ...data,
      history: [
        {
          id: `${call.startedAt}-${id}`,
          number: call.number,
          name: call.name,
          direction: call.direction,
          startedAt: call.startedAt,
          seconds: call.answeredAt ? Math.round((Date.now() - call.answeredAt) / 1000) : 0,
          answered: call.answeredAt !== null,
        },
        ...data.history,
      ],
    }));
    this.publish();
  }

  /** A two-tone ring while any incoming call waits to be answered. */
  private ring() {
    const ringing = [...this.sessions.values()].some(
      (s) => s.call.direction === "incoming" && s.call.state === "ringing",
    );
    if (ringing && !this.ringer && ringEnabled()) this.ringer = startRinger();
    if (!ringing && this.ringer) {
      this.ringer.stop();
      this.ringer = null;
    }
  }

  private session(id: string) {
    const entry = this.sessions.get(id);
    if (!entry) throw new Error("That call has ended.");
    return entry.session;
  }
  private async holdOthers(except?: string) {
    for (const { session, call } of this.sessions.values()) {
      if (call.id !== except && call.state === "active" && !call.held) await this.manager.hold(session);
    }
  }

  async call(number: string) {
    const target = cleanNumber(number);
    if (!target) return;
    await this.holdOthers();
    await this.manager.call(`sip:${target}@${this.account.domain}`);
  }
  async answer(id: string) {
    await this.holdOthers(id);
    await this.manager.answer(this.session(id));
  }
  async hangup(id: string) {
    const session = this.session(id);
    if (session instanceof Invitation && session.state === SessionState.Initial) {
      await this.manager.decline(session);
    } else {
      await this.manager.hangup(session);
    }
  }
  async setHeld(id: string, held: boolean) {
    if (held) return this.manager.hold(this.session(id));
    await this.holdOthers(id);
    await this.manager.unhold(this.session(id));
  }
  setMuted(id: string, muted: boolean) {
    const session = this.session(id);
    if (muted) this.manager.mute(session);
    else this.manager.unmute(session);
    this.patch(id, { muted: this.manager.isMuted(session) });
  }
  async dtmf(id: string, tone: string) {
    await this.manager.sendDTMF(this.session(id), tone);
  }
  /** Sends the caller to another number, or joins them to another call you hold. */
  async transfer(id: string, to: { number: string } | { callId: string }) {
    const session = this.session(id);
    const target =
      "number" in to ? `sip:${cleanNumber(to.number)}@${this.account.domain}` : this.session(to.callId);
    await this.manager.transfer(session, target, {
      // The PBX has accepted the transfer, so this leg is finished.
      requestDelegate: { onAccept: () => void this.manager.hangup(session) },
    });
  }

  // Chat ------------------------------------------------------------------

  private async sendRaw(to: string, body: string, type: string, onResult?: (ok: boolean) => void) {
    const uri = UserAgent.makeURI(`sip:${cleanNumber(to)}@${this.account.domain}`);
    if (!uri) throw new Error("That is not a valid number.");
    await new Messager(this.manager.userAgent, uri, body, type).message({
      requestDelegate: {
        onAccept: () => onResult?.(true),
        onReject: () => onResult?.(false),
      },
    });
  }

  private setStatus(id: string, status: ChatMessage["status"]) {
    updateData(this.id, (data) => ({
      ...data,
      messages: data.messages.map((m) =>
        // A receipt can overtake the PBX's own answer; never step back from delivered.
        m.id === id && m.status !== "delivered" ? { ...m, status } : m,
      ),
    }));
  }

  async sendText(to: string, body: string) {
    const peer = cleanNumber(to);
    const id = crypto.randomUUID();
    updateData(this.id, (data) => ({
      ...data,
      messages: [...data.messages, { id, peer, body, at: Date.now(), mine: true, status: "sending" }],
    }));
    try {
      await this.sendRaw(peer, body, TEXT_TYPE, (ok) => this.setStatus(id, ok ? "sent" : "failed"));
    } catch {
      this.setStatus(id, "failed");
    }
  }

  private received(peer: string, body: string) {
    updateData(this.id, (data) => ({
      ...data,
      messages: [...data.messages, { id: crypto.randomUUID(), peer, body, at: Date.now(), mine: false }],
    }));
    void this.sendRaw(peer, body, RECEIPT_TYPE).catch(() => {});
  }

  private receipt(peer: string, body: string) {
    const waiting = readData(this.id).messages.find(
      (m) => m.mine && m.peer === peer && m.body === body && m.status !== "delivered",
    );
    if (waiting) this.setStatus(waiting.id, "delivered");
  }
}

function startRinger() {
  const context = new AudioContext();
  const gain = context.createGain();
  gain.gain.value = 0;
  gain.connect(context.destination);
  const tones = [440, 480].map((frequency) => {
    const tone = context.createOscillator();
    tone.frequency.value = frequency;
    tone.connect(gain);
    tone.start();
    return tone;
  });
  const beat = () => {
    gain.gain.setValueAtTime(0.08, context.currentTime);
    gain.gain.setValueAtTime(0, context.currentTime + 1);
  };
  beat();
  const timer = setInterval(beat, 4000);
  return {
    stop() {
      clearInterval(timer);
      tones.forEach((tone) => tone.stop());
      void context.close();
    },
  };
}
