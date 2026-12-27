import { useEffect, useState } from "react";
import { useLanguage } from "./i18n";
import { useAccounts } from "./useAccounts";
import { useCalls } from "./useCalls";
import { useDialSession } from "./useDialSession";
import { listAudioDevices } from "./audioDevices";
import { setupChecks, readyForEchoCall } from "./setupChecks";

/** "Test your setup": two checks, then a call to an echo number that plays your voice back. */
export function SetupTest() {
  const { t } = useLanguage();
  const { accounts, statuses, loading } = useAccounts();
  const calls = useCalls();
  const session = useDialSession();
  const [accountId, setAccountId] = useState("");
  const [number, setNumber] = useState("*9196");
  const [microphones, setMicrophones] = useState<number | null>(null);
  useEffect(() => {
    let active = true;
    const refresh = () =>
      listAudioDevices()
        .then((list) => {
          if (active)
            setMicrophones(
              list.length ? list.filter((d) => d.input).length : null,
            );
        })
        .catch(() => active && setMicrophones(null));
    void refresh();
    const timer = setInterval(() => void refresh(), 3000);
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, []);

  const usable = accounts.filter((a) => a.enabled);
  const account = usable.find((a) => a.id === accountId) ?? usable[0];
  const checks = setupChecks(
    statuses.find((s) => s.accountId === account?.id)?.state,
    microphones,
  );
  const inCall = calls.rows.some((c) => c.state !== "ended");
  const ready =
    !!account &&
    readyForEchoCall(checks) &&
    !inCall &&
    calls.available &&
    !calls.busy &&
    !session.busy &&
    !!number.trim();

  return (
    <div className="setup-test">
      <h3>{t("Test your setup")}</h3>
      <p>
        {t(
          "The echo test plays your own voice back a moment after you speak. If you hear yourself, sound works both ways.",
        )}
      </p>
      {!account ? (
        <p>
          {loading ? t("Connecting…") : t("Add and enable an account first.")}
        </p>
      ) : (
        <>
          {usable.length > 1 && (
            <label>
              {t("Account")}
              <select
                value={account.id}
                onChange={(e) => setAccountId(e.target.value)}
              >
                {usable.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.label}
                  </option>
                ))}
              </select>
            </label>
          )}
          <ul>
            {checks.map((check) => (
              <li
                key={check.kind}
                className={`setup-test__check--${check.state}`}
              >
                {t(check.label)}
              </li>
            ))}
          </ul>
          <label>
            {t("Echo test number")}
            <input value={number} onChange={(e) => setNumber(e.target.value)} />
          </label>
          <button
            type="button"
            disabled={!ready}
            onClick={() =>
              void session.dial(account.id, number.trim(), calls.request)
            }
          >
            {t("Call the echo test")}
          </button>
          {inCall && <p>{t("Hang up to run the test again.")}</p>}
          {(session.error || calls.error) && (
            <p role="alert">{t(session.error || calls.error)}</p>
          )}
        </>
      )}
    </div>
  );
}
