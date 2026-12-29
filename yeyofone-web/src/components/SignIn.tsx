"use client";

import Image from "next/image";
import { useState, type FormEvent } from "react";
import { defaults } from "@/lib/config";
import { signIn } from "@/lib/session";
import { input, primary } from "./ui";

export default function SignIn() {
  const [extension, setExtension] = useState("");
  const [password, setPassword] = useState("");
  const [server, setServer] = useState(defaults.server);
  const [domain, setDomain] = useState(defaults.domain);
  const [error, setError] = useState("");

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!server.startsWith("wss://") && !server.startsWith("ws://localhost")) {
      return setError("The server address must start with wss://");
    }
    try {
      signIn({ server, domain: domain.trim(), extension: extension.trim(), password });
    } catch {
      setError("Check the server address and domain.");
    }
  }

  return (
    <main className="flex min-h-dvh items-center justify-center bg-navy p-4">
      <form onSubmit={submit} className={"w-full max-w-sm space-y-4 rounded-[2.5rem] bg-white p-8"}>
        <div className="flex items-center gap-3">
          <Image src="/logo.svg" alt="" width={40} height={38} />
          <h1 className="text-3xl font-extrabold text-navy">YeyoFone</h1>
        </div>
        <p className="text-sm text-slate-500">Sign in with your extension to make and receive calls.</p>
        <label className="block space-y-1 text-sm font-medium">
          Extension
          <input className={input} value={extension} onChange={(e) => setExtension(e.target.value)} autoComplete="username" required />
        </label>
        <label className="block space-y-1 text-sm font-medium">
          Password
          <input className={input} type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
        </label>
        <details className="text-sm">
          <summary className="cursor-pointer text-slate-500">Server settings</summary>
          <div className="mt-3 space-y-3">
            <label className="block space-y-1 font-medium">
              Server
              <input className={input} value={server} onChange={(e) => setServer(e.target.value)} required />
            </label>
            <label className="block space-y-1 font-medium">
              Domain
              <input className={input} value={domain} onChange={(e) => setDomain(e.target.value)} required />
            </label>
          </div>
        </details>
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
        <button className={`${primary} w-full`}>Sign in</button>
      </form>
    </main>
  );
}
