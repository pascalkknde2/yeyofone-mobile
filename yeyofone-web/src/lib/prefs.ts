"use client";

import { useSyncExternalStore } from "react";

/** This browser's choices, shared by every account signed in here. */
const DEFAULTS = {
  ring: "on",
  dnd: "off",
  notify: "off",
  mic: "",
  speaker: "",
  voicemail: "*97",
  meetingName: "",
};
export type Pref = keyof typeof DEFAULTS;

const listeners = new Set<() => void>();

export function readPref(name: Pref): string {
  try {
    return localStorage.getItem(`yeyofone:${name}`) ?? DEFAULTS[name];
  } catch {
    return DEFAULTS[name];
  }
}

export function setPref(name: Pref, value: string) {
  try {
    localStorage.setItem(`yeyofone:${name}`, value);
  } catch {
    // Storage blocked: the choice cannot be kept.
  }
  listeners.forEach((listener) => listener());
}

function watch(listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

export const usePref = (name: Pref) =>
  useSyncExternalStore(
    watch,
    () => readPref(name),
    () => DEFAULTS[name],
  );
