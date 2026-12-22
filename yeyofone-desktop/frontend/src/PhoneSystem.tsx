import { useCallback, useEffect, useState } from "react";
import { isTauri } from "@tauri-apps/api/core";
import { useLanguage } from "./i18n";
import { aiError } from "./ai";
import {
  AGENT_STATUSES,
  agentOnline,
  parseFaxes,
  parseForwarding,
  parseHotDesk,
  validDesk,
  parseQueues,
  parseRingGroups,
  pbxCommand,
  type FaxBox,
  type ForwardKind,
  type ForwardingExtension,
  type HotDeskExtension,
  type Queue,
  type RingGroup,
} from "./pbx";
import { RingGroupEditor } from "./RingGroupEditor";
import { Forwarding } from "./Forwarding";
import { usePbxStatus } from "./PbxSettings";
import "./ai.css";

export type PhoneTab =
  "forwarding" | "ring-groups" | "queues" | "fax" | "hot-desk";
type Tab = PhoneTab;

/** Ring groups, call queues and fax from the PBX add-on, for the signed-in FusionPBX user. */
export function PhoneSystem({
  onSettings,
  initialTab = "ring-groups",
}: {
  onSettings: () => void;
  initialTab?: PhoneTab;
}) {
  const { t, language } = useLanguage();
  const { status } = usePbxStatus();
  const [tab, setTab] = useState<Tab>(initialTab);
  const [groups, setGroups] = useState<RingGroup[]>([]);
  const [queues, setQueues] = useState<Queue[]>([]);
  const [faxes, setFaxes] = useState<FaxBox[]>([]);
  const [desks, setDesks] = useState<HotDeskExtension[]>([]);
  const [forwarding, setForwarding] = useState<ForwardingExtension[]>([]);
  const [note, setNote] = useState("");
  const [deskInput, setDeskInput] = useState<Record<string, string>>({});
  const [error, setError] = useState("");
  const [busy, setBusy] = useState("");
  const [editing, setEditing] = useState("");

  const me = status?.me;
  const ready = !!status?.configured;
  const allowed: Record<Tab, boolean> = {
    "ring-groups": !!me?.ringGroups,
    queues: !!me?.queues,
    fax: !!me?.fax,
    "hot-desk": !!me?.hotDesk,
    forwarding: !!me?.forwarding,
  };

  const load = useCallback(async () => {
    if (!isTauri() || !ready) return;
    try {
      if (tab === "ring-groups" && allowed[tab])
        setGroups(parseRingGroups(await pbxCommand("ringGroups")));
      if (tab === "queues" && allowed[tab])
        setQueues(parseQueues(await pbxCommand("queues")));
      if (tab === "fax" && allowed[tab])
        setFaxes(parseFaxes(await pbxCommand("faxes")));
      if (tab === "hot-desk" && allowed[tab])
        setDesks(parseHotDesk(await pbxCommand("hotDesk")));
      if (tab === "forwarding" && allowed[tab])
        setForwarding(parseForwarding(await pbxCommand("forwarding")));
      setError("");
    } catch (e) {
      setError(aiError(e, "The phone system is unavailable."));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [
    ready,
    tab,
    me?.ringGroups,
    me?.queues,
    me?.fax,
    me?.hotDesk,
    me?.forwarding,
  ]);

  useEffect(() => {
    void load();
    // Queues change by the second; the rest rarely.
    const timer = setInterval(
      () => void load(),
      tab === "queues" ? 5_000 : 60_000,
    );
    return () => clearInterval(timer);
  }, [load, tab]);

  async function act(
    id: string,
    action: string,
    extra: Record<string, unknown>,
  ) {
    setBusy(id);
    try {
      await pbxCommand(action, extra);
      await load();
    } catch (e) {
      setError(aiError(e, "The PBX request failed."));
    } finally {
      setBusy("");
    }
  }

  async function saveGroup(uuid: string, payload: Record<string, unknown>) {
    setBusy(uuid);
    setNote("");
    try {
      await pbxCommand("ringGroupSave", { uuid, ...payload });
      // Read it back from the PBX, so what's shown is what is really set.
      setGroups(parseRingGroups(await pbxCommand("ringGroups")));
      setEditing("");
      setError("");
      setNote("Ring group saved on your PBX.");
    } catch (e) {
      setError(aiError(e, "Couldn't save the ring group."));
    } finally {
      setBusy("");
    }
  }

  async function setRule(
    extension: string,
    kind: ForwardKind,
    destination: string,
    ringSeconds?: number,
  ) {
    const id = `${extension}:${kind}`;
    setBusy(id);
    setNote("");
    try {
      await pbxCommand("forwardingSet", {
        extension,
        kind,
        destination,
        ...(ringSeconds === undefined ? {} : { ringSeconds }),
      });
      // Read it back from the PBX, so what's shown is what is really set.
      setForwarding(parseForwarding(await pbxCommand("forwarding")));
      setError("");
      setNote(
        destination ? "Forwarding saved on your PBX." : "Forwarding off.",
      );
    } catch (e) {
      setError(aiError(e, "The PBX request failed."));
    } finally {
      setBusy("");
    }
  }

  async function openFax(uuid: string, type: string) {
    setBusy(uuid);
    try {
      const value = (await pbxCommand("faxFile", { uuid })) as {
        mime?: string;
        base64?: string;
      };
      if (!value?.base64 || !value.mime) throw Error("Invalid fax.");
      const link = document.createElement("a");
      link.href = `data:${value.mime};base64,${value.base64}`;
      link.download = `fax-${uuid.slice(0, 8)}.${type === "tif" ? "tif" : "pdf"}`;
      link.click();
    } catch (e) {
      setError(aiError(e, "The fax couldn't be downloaded."));
    } finally {
      setBusy("");
    }
  }

  const tabs: [Tab, string][] = [
    ["forwarding", "Forwarding"],
    ["ring-groups", "Ring groups"],
    ["queues", "Queues"],
    ["fax", "Fax"],
    ["hot-desk", "Hot desk"],
  ];

  return (
    <section className="standalone ai-insights live-calls">
      <h1>{t("Phone system")}</h1>
      <p className="ai-insights__intro">
        {t(
          "Your PBX's ring groups, call queues and fax boxes. What you can change depends on your FusionPBX permissions.",
        )}
      </p>
      {error && (
        <p className="ai-error" role="alert">
          {t(error)}
        </p>
      )}
      {status && !ready && (
        <div className="ai-callout">
          <span>
            {t("Connect your PBX in Settings › AI assistant to use this page.")}
          </span>
          <button className="ai-button" onClick={onSettings}>
            {t("Open settings")}
          </button>
        </div>
      )}
      <div className="live-modes" role="tablist">
        {tabs.map(([id, label]) => (
          <button
            key={id}
            role="tab"
            aria-selected={tab === id}
            className={tab === id ? "is-active" : ""}
            onClick={() => setTab(id)}
          >
            {t(label)}
          </button>
        ))}
      </div>
      {ready && me && !allowed[tab] && (
        <p className="ai-empty">
          {t("Your FusionPBX user doesn't have permission for this.")}
        </p>
      )}

      {note && !error && (
        <p className="transcribe__note" role="status">
          {t(note)}
        </p>
      )}
      {ready && allowed[tab] && tab === "forwarding" && (
        <Forwarding items={forwarding} busy={busy} onSet={setRule} />
      )}

      {ready &&
        allowed[tab] &&
        tab === "ring-groups" &&
        (groups.length === 0 ? (
          <p className="ai-empty">{t("No ring groups on this PBX.")}</p>
        ) : (
          <ul className="live-list">
            {groups.map((g) => (
              <li key={g.uuid} className="live-row">
                <span
                  className={`live-dot ${g.enabled ? "live-dot--talking" : ""}`}
                />
                <div>
                  <strong>
                    {g.name} · {g.extension}
                  </strong>
                  <small>
                    {t(g.strategy || "—")} ·{" "}
                    {g.destinations
                      .filter((d) => d.enabled)
                      .map((d) => d.number)
                      .join(", ") || t("No destinations")}
                  </small>
                  {g.description && <small>{g.description}</small>}
                </div>
                {me?.ringGroupEdit && (
                  <>
                    <button
                      className="ai-row-button"
                      disabled={busy === g.uuid}
                      onClick={() =>
                        setEditing(editing === g.uuid ? "" : g.uuid)
                      }
                    >
                      {t("Edit")}
                    </button>
                    <button
                      className="ai-row-button"
                      disabled={busy === g.uuid}
                      onClick={() =>
                        void act(g.uuid, "ringGroupToggle", {
                          uuid: g.uuid,
                          value: g.enabled ? "false" : "true",
                        })
                      }
                    >
                      {t(g.enabled ? "Disable" : "Enable")}
                    </button>
                  </>
                )}
                {me?.ringGroupEdit && editing === g.uuid && (
                  <RingGroupEditor
                    group={g}
                    busy={busy === g.uuid}
                    onCancel={() => setEditing("")}
                    onSave={(payload) => void saveGroup(g.uuid, payload)}
                  />
                )}
              </li>
            ))}
          </ul>
        ))}

      {ready &&
        allowed[tab] &&
        tab === "queues" &&
        (queues.length === 0 ? (
          <p className="ai-empty">{t("No call queues on this PBX.")}</p>
        ) : (
          queues.map((q) => (
            <div key={q.uuid} className="voicemail-messages">
              <h2>
                {q.name} · {q.extension}
              </h2>
              <p className="ai-settings__note">
                {t("Waiting")}: {q.waiting ?? "—"} · {t(q.strategy || "—")}
              </p>
              {q.agents.length === 0 ? (
                <p className="ai-empty">{t("No agents in this queue.")}</p>
              ) : (
                <ul className="live-list">
                  {q.agents.map((a) => (
                    <li key={a.uuid} className="live-row">
                      <span
                        className={`live-dot ${a.status === "Available" ? "live-dot--talking" : ""}`}
                      />
                      <div>
                        <strong>{a.name || a.id}</strong>
                        <small>
                          {a.id} · {t(a.status || "Logged Out")}
                          {agentOnline(a.status) ? "" : ""}
                        </small>
                      </div>
                      {a.mine && (
                        <select
                          aria-label={t("My status")}
                          value={
                            AGENT_STATUSES.find((s) => s === a.status) ??
                            "Logged Out"
                          }
                          disabled={busy === a.uuid}
                          onChange={(e) =>
                            void act(a.uuid, "agentStatus", {
                              uuid: a.uuid,
                              value: e.target.value,
                            })
                          }
                        >
                          {AGENT_STATUSES.map((s) => (
                            <option key={s} value={s}>
                              {t(s)}
                            </option>
                          ))}
                        </select>
                      )}
                    </li>
                  ))}
                </ul>
              )}
            </div>
          ))
        ))}

      {ready &&
        allowed[tab] &&
        tab === "fax" &&
        (faxes.length === 0 ? (
          <p className="ai-empty">
            {t("No fax boxes are linked to your user.")}
          </p>
        ) : (
          faxes.map((f) => (
            <div key={f.uuid} className="voicemail-messages">
              <h2>
                {f.name} · {f.extension}
              </h2>
              {f.files.length === 0 ? (
                <p className="ai-empty">{t("No faxes yet.")}</p>
              ) : (
                <ul className="live-list">
                  {f.files.map((file) => (
                    <li key={file.uuid} className="live-row">
                      <span
                        className={`live-dot ${file.read || file.direction === "sent" ? "" : "live-dot--talking"}`}
                      />
                      <div>
                        <strong>
                          {t(file.direction === "sent" ? "Sent to" : "From")}{" "}
                          {file.remote || t("Unknown")}
                        </strong>
                        <small>
                          {new Date(file.epoch * 1000).toLocaleString(
                            language,
                            {
                              dateStyle: "medium",
                              timeStyle: "short",
                            },
                          )}{" "}
                          · {file.type.toUpperCase()}
                        </small>
                      </div>
                      <button
                        className="ai-row-button"
                        disabled={busy === file.uuid}
                        onClick={() => void openFax(file.uuid, file.type)}
                      >
                        {t("Download")}
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          ))
        ))}

      {ready &&
        allowed[tab] &&
        tab === "hot-desk" &&
        (desks.length === 0 ? (
          <p className="ai-empty">
            {t("No extensions are linked to your user.")}
          </p>
        ) : (
          <>
            <p className="ai-settings__note">
              {t(
                "Sign in at a desk to ring it as well as your extension. Sign out to stop.",
              )}
            </p>
            <ul className="live-list">
              {desks.map((d) => {
                const input = deskInput[d.extension] ?? "";
                return (
                  <li key={d.extension} className="live-row">
                    <span
                      className={`live-dot ${d.signedIn ? "live-dot--talking" : ""}`}
                    />
                    <div>
                      <strong>
                        {t("Extension")} {d.extension}
                      </strong>
                      <small>
                        {d.signedIn
                          ? `${t("Also ringing")} ${d.desks.join(", ")}`
                          : t("Not signed in at a desk")}
                      </small>
                    </div>
                    {!d.signedIn && (
                      <input
                        aria-label={t("Desk number")}
                        placeholder={t("Desk number")}
                        inputMode="numeric"
                        value={input}
                        onChange={(e) =>
                          setDeskInput((old) => ({
                            ...old,
                            [d.extension]: e.target.value,
                          }))
                        }
                      />
                    )}
                    <button
                      className="ai-row-button"
                      disabled={
                        busy === d.extension ||
                        (!d.signedIn && !validDesk(input, d.extension))
                      }
                      onClick={() =>
                        void act(
                          d.extension,
                          d.signedIn ? "hotDeskSignOut" : "hotDeskSignIn",
                          {
                            extension: d.extension,
                            desk: d.signedIn ? undefined : input,
                          },
                        )
                      }
                    >
                      {t(d.signedIn ? "Sign out" : "Sign in")}
                    </button>
                  </li>
                );
              })}
            </ul>
          </>
        ))}
    </section>
  );
}
