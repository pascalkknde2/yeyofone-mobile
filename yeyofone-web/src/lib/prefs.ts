const KEY = "yeyofone:ring";
const listeners = new Set<() => void>();

export const ringEnabled = () => localStorage.getItem(KEY) !== "off";

export function setRingEnabled(on: boolean) {
  localStorage.setItem(KEY, on ? "on" : "off");
  listeners.forEach((listener) => listener());
}

export function watchRing(listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}
