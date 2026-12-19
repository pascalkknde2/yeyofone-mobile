import { useEffect, useState } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { useLanguage } from "./i18n";

/** Off unless the user turns it on. The operating system holds the real answer. */
export function LaunchAtLoginView({
  enabled,
  failed,
  onChange,
}: {
  enabled: boolean;
  failed: boolean;
  onChange: (next: boolean) => void;
}) {
  const { t } = useLanguage();
  return (
    <div className="call-waiting-setting">
      <label className="account-check">
        <input
          type="checkbox"
          checked={enabled}
          onChange={(e) => onChange(e.target.checked)}
        />
        {t("Open YeyoFone when I sign in")}
      </label>
      <p>
        {t(
          "YeyoFone starts in the tray without a window, so your phone is ready to ring. Off by default.",
        )}
      </p>
      {failed && (
        <p role="alert">
          {t("The computer did not accept the change. Try again.")}
        </p>
      )}
    </div>
  );
}

export function LaunchAtLogin() {
  const [enabled, setEnabled] = useState(false);
  const [failed, setFailed] = useState(false);
  async function read() {
    try {
      setEnabled(Boolean(await invoke("launch_at_login_status")));
    } catch {
      setEnabled(false);
    }
  }
  useEffect(() => {
    if (isTauri()) void read();
  }, []);
  // A browser preview has no operating system to ask.
  if (!isTauri()) return null;
  async function change(next: boolean) {
    setFailed(false);
    try {
      await invoke("launch_at_login_set", { enabled: next });
    } catch {
      setFailed(true);
    }
    await read();
  }
  return (
    <LaunchAtLoginView
      enabled={enabled}
      failed={failed}
      onChange={(next) => void change(next)}
    />
  );
}
