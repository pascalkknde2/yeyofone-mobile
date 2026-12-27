import { useState } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { useLanguage } from "./i18n";
import { parseRegistrations, type RegistrationStatus } from "./registration";
import { listAudioDevices, loadAudioChoice } from "./audioDevices";
import { buildReport, diagnose, type DiagnosticsAccount } from "./diagnostics";

type Results = {
  accounts: DiagnosticsAccount[];
  statuses: RegistrationStatus[];
  online: boolean;
  report: string;
};

/** A microphone or speaker as the report names it: the choice, and whether it is there. */
function described(chosen: string, names: string[] | null): string {
  if (names === null) return "unknown";
  if (!chosen) return `system default (${names.length} available)`;
  return names.includes(chosen) ? chosen : `${chosen} (not connected)`;
}

async function gather(): Promise<Results> {
  const listId = crypto.randomUUID();
  const list = await invoke<{ requestId: string; data: DiagnosticsAccount[] }>(
    "accounts_command",
    { request: { schemaVersion: 1, requestId: listId, action: "list" } },
  );
  if (list.requestId !== listId || !Array.isArray(list.data))
    throw new Error("malformed accounts response");
  const statusId = crypto.randomUUID();
  // Without the call engine the report still says what the accounts are set to.
  const statuses = await invoke("registration_command", {
    request: { schemaVersion: 1, requestId: statusId, action: "status" },
  })
    .then((wire) => parseRegistrations(wire, statusId))
    .catch(() => [] as RegistrationStatus[]);
  const devices = await listAudioDevices().catch(() => null);
  const choice = loadAudioChoice();
  const names = (key: "input" | "output") =>
    devices?.length ? devices.filter((d) => d[key]).map((d) => d.name) : null;
  const online = navigator.onLine;
  return {
    accounts: list.data,
    statuses,
    online,
    report: buildReport({
      generatedAt: new Date(),
      build: import.meta.env.VITE_APP_BUILD || "local build",
      online,
      microphone: described(choice.input, names("input")),
      speaker: described(choice.output, names("output")),
      accounts: list.data,
      statuses,
    }),
  };
}

export function DiagnosticsSettings() {
  const { t } = useLanguage();
  const [results, setResults] = useState<Results | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  if (!isTauri()) return null;
  async function run() {
    setBusy(true);
    setMessage("");
    try {
      setResults(await gather());
    } catch {
      setResults(null);
      setMessage("The check could not run. Try again.");
    } finally {
      setBusy(false);
    }
  }
  async function copy(report: string) {
    try {
      await navigator.clipboard.writeText(report);
      setMessage("Copied");
    } catch {
      setMessage("Couldn't copy. Select the text and copy it instead.");
    }
  }
  return (
    <div className="diagnostics">
      <p>
        {t(
          "See why an account is not working, and copy a report for whoever supports you.",
        )}
      </p>
      <button type="button" disabled={busy} onClick={() => void run()}>
        {t(results ? "Check again" : "Check accounts")}
      </button>
      {results && (
        <>
          {!results.accounts.length && <p>{t("No SIP accounts saved.")}</p>}
          <ul>
            {results.accounts.map((a) => {
              const d = diagnose(
                a.enabled,
                results.online,
                results.statuses.find((s) => s.accountId === a.id),
              );
              return (
                <li key={a.id}>
                  <strong>
                    {a.username}@{a.host}
                  </strong>
                  : {t(d.title)}
                  {d.fix && <p>{t(d.fix)}</p>}
                </li>
              );
            })}
          </ul>
          <textarea
            readOnly
            rows={10}
            aria-label={t("Diagnostics report")}
            value={results.report}
          />
          <p>
            {t(
              "The report contains your extension and server address, no passwords.",
            )}
          </p>
          <button type="button" onClick={() => void copy(results.report)}>
            {t("Copy report")}
          </button>
        </>
      )}
      {message && <p role="status">{t(message)}</p>}
    </div>
  );
}
