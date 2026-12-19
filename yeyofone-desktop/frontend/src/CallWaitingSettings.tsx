import { useEffect, useState } from "react";
import { useLanguage } from "./i18n";
import {
  applyCallWaiting,
  loadCallWaiting,
  saveCallWaiting,
} from "./callWaiting";

/** Sends the saved call waiting choice to the call engine when the app opens. */
export function useApplyCallWaiting() {
  useEffect(() => {
    void applyCallWaiting(loadCallWaiting());
  }, []);
}

export function CallWaitingSettings() {
  const { t } = useLanguage();
  const [enabled, setEnabled] = useState(loadCallWaiting);
  const [failed, setFailed] = useState(false);
  async function change(next: boolean) {
    setEnabled(next);
    saveCallWaiting(next);
    setFailed(!(await applyCallWaiting(next)));
  }
  return (
    <div className="call-waiting-setting">
      <label className="account-check">
        <input
          type="checkbox"
          checked={enabled}
          onChange={(e) => void change(e.target.checked)}
        />
        {t("Call waiting")}
      </label>
      <p>
        {t(
          "A second caller rings while you are on a call, and you can hold the first call to answer. Off, a second caller hears busy.",
        )}
      </p>
      {failed && (
        <p role="alert">
          {t("The call engine did not accept the change. Try again.")}
        </p>
      )}
    </div>
  );
}
