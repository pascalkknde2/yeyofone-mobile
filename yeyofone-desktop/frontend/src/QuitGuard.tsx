import { useEffect, useRef, useState } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { useLanguage } from "./i18n";
import "./quit-guard.css";

// Quitting while a call is on would drop it, so the app asks first. The desktop side sends
// "quit-requested" when someone chooses Quit (tray menu, Cmd+Q) during a call.
export function QuitPrompt({
  open,
  onStay,
  onQuit,
}: {
  open: boolean;
  onStay: () => void;
  onQuit: () => void;
}) {
  const { t } = useLanguage();
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const node = dialog.current;
    if (!node) return;
    if (open && !node.open) node.showModal();
    if (!open && node.open) node.close();
  }, [open]);
  return (
    <dialog
      ref={dialog}
      className="quit-guard"
      aria-labelledby="quit-guard-title"
      onCancel={(event) => {
        event.preventDefault();
        onStay();
      }}
    >
      <h2 id="quit-guard-title">{t("Quit while on a call?")}</h2>
      <p>{t("Quitting ends your call. Stay to keep talking.")}</p>
      <div className="quit-guard-actions">
        <button type="button" autoFocus onClick={onStay}>
          {t("Keep the call")}
        </button>
        <button type="button" className="danger" onClick={onQuit}>
          {t("Quit and end the call")}
        </button>
      </div>
    </dialog>
  );
}

export function QuitGuard() {
  const [open, setOpen] = useState(false);
  useEffect(() => {
    if (!isTauri()) return;
    let active = true;
    let unlisten: undefined | (() => void);
    void listen("quit-requested", () => {
      if (active) setOpen(true);
    }).then((fn) => {
      if (active) unlisten = fn;
      else fn();
    });
    return () => {
      active = false;
      unlisten?.();
    };
  }, []);
  return (
    <QuitPrompt
      open={open}
      onStay={() => setOpen(false)}
      onQuit={() => void invoke("quit_app")}
    />
  );
}
