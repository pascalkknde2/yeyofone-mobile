import { readPref } from "./prefs";

/** A desktop notification while this tab is in the background, if the user turned them on. */
export function notify(title: string, body: string, tag: string) {
  if (readPref("notify") !== "on" || !document.hidden) return null;
  if (typeof Notification === "undefined" || Notification.permission !== "granted") return null;
  try {
    const note = new Notification(title, { body, tag, icon: "/logo.svg" });
    note.onclick = () => {
      window.focus();
      note.close();
    };
    return note;
  } catch {
    // Some mobile browsers only allow notifications from a service worker.
    return null;
  }
}
