"use client";

import { useEffect, useState } from "react";
import { setPref, usePref, type Pref } from "@/lib/prefs";
import { input, secondary } from "./ui";

export default function MySettings() {
  const ring = usePref("ring") === "on";
  const dnd = usePref("dnd") === "on";
  const notifications = usePref("notify") === "on";
  const voicemail = usePref("voicemail");
  const [devices, setDevices] = useState<MediaDeviceInfo[]>([]);
  const [problem, setProblem] = useState("");
  const canChooseSpeaker = typeof HTMLMediaElement !== "undefined" && "setSinkId" in HTMLMediaElement.prototype;

  useEffect(() => {
    const media = navigator.mediaDevices;
    if (!media) return;
    const load = () => void media.enumerateDevices().then(setDevices, () => {});
    load();
    media.addEventListener("devicechange", load);
    return () => media.removeEventListener("devicechange", load);
  }, []);

  // Browsers hide device names until the microphone has been allowed once.
  async function showDevices() {
    setProblem("");
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      stream.getTracks().forEach((track) => track.stop());
      setDevices(await navigator.mediaDevices.enumerateDevices());
    } catch {
      setProblem("Allow this site to use your microphone to list your devices.");
    }
  }

  async function toggleNotifications(on: boolean) {
    setProblem("");
    if (!on) return setPref("notify", "off");
    const permission = typeof Notification === "undefined" ? "denied" : await Notification.requestPermission();
    if (permission === "granted") setPref("notify", "on");
    else setProblem("This browser is blocking notifications for this site.");
  }

  const check = (label: string, checked: boolean, onChange: (on: boolean) => void) => (
    <label className="flex items-center gap-3 font-medium">
      <input type="checkbox" className="size-5 accent-navy" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      {label}
    </label>
  );

  const picker = (label: string, pref: Pref, kind: MediaDeviceKind) => (
    <DevicePicker label={label} pref={pref} devices={devices.filter((d) => d.kind === kind && d.deviceId && d.label)} />
  );

  return (
    <>
      {check("Play a ring sound for incoming calls", ring, (on) => setPref("ring", on ? "on" : "off"))}
      {check("Show a notification when this tab is in the background", notifications, (on) => void toggleNotifications(on))}
      {check("Do not disturb: turn away incoming calls", dnd, (on) => setPref("dnd", on ? "on" : "off"))}
      {picker("Microphone", "mic", "audioinput")}
      {canChooseSpeaker && picker("Speaker for calls", "speaker", "audiooutput")}
      <button className={secondary} onClick={() => void showDevices()}>Find my microphones and speakers</button>
      <label className="block space-y-1 font-medium">
        Voicemail number
        <input className={input} value={voicemail} onChange={(e) => setPref("voicemail", e.target.value.trim())} inputMode="tel" />
      </label>
      {problem && <p role="alert" className="text-sm text-red-700">{problem}</p>}
    </>
  );
}

function DevicePicker({ label, pref, devices }: { label: string; pref: Pref; devices: MediaDeviceInfo[] }) {
  const chosen = usePref(pref);
  return (
    <label className="block space-y-1 font-medium">
      {label}
      <select className={input} value={devices.some((d) => d.deviceId === chosen) ? chosen : ""} onChange={(e) => setPref(pref, e.target.value)}>
        <option value="">System default</option>
        {devices.filter((d) => d.deviceId !== "default").map((d) => (
          <option key={d.deviceId} value={d.deviceId}>{d.label}</option>
        ))}
      </select>
    </label>
  );
}
