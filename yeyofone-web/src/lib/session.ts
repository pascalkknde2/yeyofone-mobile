"use client";

import { useSyncExternalStore } from "react";
import { Phone, type Account } from "./phone";

// The password stays for this browser tab only, so a reload keeps you signed in.
const KEY = "yeyofone:session";
let phone: Phone | null = null;
let restored = false;
const listeners = new Set<() => void>();

function start(account: Account) {
  phone = new Phone(account);
  void phone.start();
  listeners.forEach((listener) => listener());
}

export function signIn(account: Account) {
  sessionStorage.setItem(KEY, JSON.stringify(account));
  void phone?.stop();
  start(account);
}

export function signOut() {
  sessionStorage.removeItem(KEY);
  void phone?.stop();
  phone = null;
  listeners.forEach((listener) => listener());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  if (!restored) {
    restored = true;
    const saved = sessionStorage.getItem(KEY);
    if (saved) queueMicrotask(() => start(JSON.parse(saved) as Account));
  }
  return () => void listeners.delete(listener);
}

export const usePhone = () =>
  useSyncExternalStore(
    subscribe,
    () => phone,
    () => null,
  );
