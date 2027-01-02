"use client";

import { useSyncExternalStore } from "react";
import { endMeetingSession } from "./meetingSession";
import { Phone, type Account } from "./phone";

// The password is never written to browser storage, so a reload asks for it again.
let phone: Phone | null = null;
const listeners = new Set<() => void>();

function start(account: Account) {
  phone = new Phone(account);
  void phone.start();
  listeners.forEach((listener) => listener());
}

export function signIn(account: Account) {
  void phone?.stop();
  start(account);
}

export function signOut() {
  endMeetingSession();
  void phone?.stop();
  phone = null;
  listeners.forEach((listener) => listener());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

export const usePhone = () =>
  useSyncExternalStore(
    subscribe,
    () => phone,
    () => null,
  );
