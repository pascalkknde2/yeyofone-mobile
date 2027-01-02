"use client";

import type { Voicemail } from "@/lib/voicemail";
import Stat from "./Stat";
import { primary, widePane } from "./ui";

export default function Inbox({ voicemail, number, ready, onCall }: { voicemail: Voicemail | null; number: string; ready: boolean; onCall: (n: string) => void }) {
  return (
    <main className={widePane}>
      {voicemail ? (
        <div className="grid max-w-xl grid-cols-2 gap-3">
          <Stat label="New messages" value={voicemail.fresh} tone={voicemail.fresh ? "text-red-600" : "text-navy"} />
          <Stat label="Saved messages" value={voicemail.saved} />
        </div>
      ) : (
        <p className="max-w-xl rounded-3xl bg-panel p-5 text-slate-500">The phone system has not said how many messages are waiting. You can still call your voicemail.</p>
      )}
      <button className={`${primary} !bg-[#2a9d55]`} disabled={!ready || !number} onClick={() => onCall(number)}>
        Listen to voicemail
      </button>
      <p className="max-w-xl text-sm text-slate-500">
        This calls {number || "your voicemail number"}. Use the keypad on the call to enter your PIN and play messages. The number can be changed in Settings › My settings.
      </p>
    </main>
  );
}
