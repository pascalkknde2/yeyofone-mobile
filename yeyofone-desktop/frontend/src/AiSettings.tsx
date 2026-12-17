import { useCallback, useEffect, useState } from "react";
import { isTauri } from "@tauri-apps/api/core";
import { useLanguage } from "./i18n";
import {
  aiCommand,
  aiError,
  isSuggested,
  megabytes,
  parseStatus,
  selectedProvider,
  validModelName,
  type AiStatus,
} from "./ai";
import "./ai.css";

/** Reads the AI status; polls while a model downloads. */
export function useAiStatus() {
  const [status, setStatus] = useState<AiStatus | null>(null);
  const refresh = useCallback(async () => {
    if (!isTauri()) return;
    try {
      setStatus(parseStatus(await aiCommand("status")));
    } catch {
      setStatus(null);
    }
  }, []);
  useEffect(() => {
    void refresh();
  }, [refresh]);
  const downloading = !!status?.download && !status.download.error;
  useEffect(() => {
    if (!downloading) return;
    const timer = setInterval(() => void refresh(), 1000);
    return () => clearInterval(timer);
  }, [downloading, refresh]);
  return { status, setStatus, refresh };
}

export function AiSettings() {
  const { t } = useLanguage();
  const { status, setStatus } = useAiStatus();
  const [key, setKey] = useState("");
  const [custom, setCustom] = useState("");
  const [editingModel, setEditingModel] = useState(false);
  const [test, setTest] = useState<{ ok: boolean; text: string } | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function run(action: string, extra: Record<string, unknown> = {}) {
    setBusy(true);
    setError("");
    try {
      const next = parseStatus(await aiCommand(action, extra));
      if (next) setStatus(next);
      return true;
    } catch (e) {
      setError(aiError(e));
      return false;
    } finally {
      setBusy(false);
    }
  }

  if (!isTauri())
    return (
      <p className="ai-settings__note">
        {t("AI features are available in the desktop app.")}
      </p>
    );
  if (!status)
    return <p className="ai-settings__note">{t("Loading AI settings…")}</p>;
  const download = status.download;
  const selected = status.models.find(
    (m) => m.id === status.settings.whisperModel,
  );
  const ready = status.hasKey && !!selected?.installed;

  const provider = selectedProvider(status);
  const typedModel = !isSuggested(provider, status.settings.model);

  async function check() {
    setBusy(true);
    setTest(null);
    try {
      await aiCommand("test");
      setTest({ ok: true, text: "It works." });
    } catch (e) {
      setTest({ ok: false, text: aiError(e) });
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="ai-settings">
      <p className="ai-settings__intro">
        {provider.local
          ? t(
              "Calls are transcribed on this Mac and the notes are written on this computer. Nothing leaves it.",
            )
          : `${t(
              "Calls are transcribed on this Mac; audio never leaves it. Only the text transcript is sent to",
            )} ${provider.name} ${t("to write notes.")}`}
      </p>
      {error && (
        <p className="ai-error" role="alert">
          {t(error)}
        </p>
      )}

      <div
        className="ai-providers"
        role="radiogroup"
        aria-label={t("AI service")}
      >
        <strong>{t("AI service")}</strong>
        {status.providers.map((p) => (
          <label
            key={p.id}
            className={`ai-provider ${p.id === provider.id ? "is-active" : ""}`}
          >
            <input
              type="radio"
              name="ai-provider"
              checked={p.id === provider.id}
              disabled={busy}
              onChange={() => {
                setTest(null);
                setEditingModel(false);
                void run("settings", { provider: p.id });
              }}
            />
            <span className="ai-provider__name">{p.label}</span>
            <small className="ai-provider__state">
              {p.local
                ? t("On this computer")
                : p.hasKey
                  ? `✓ ${t("Key saved")}`
                  : t("Key needed")}
            </small>
          </label>
        ))}
      </div>

      {provider.needsKey && (
        <div className="ai-settings__row">
          <div>
            <strong>
              {provider.name} {t("API key")}
            </strong>
            <small>
              {provider.hasKey
                ? t("Saved in your secure password store.")
                : `${t("Create one at")} ${provider.keySite}.`}
            </small>
          </div>
          {provider.hasKey ? (
            <button
              disabled={busy}
              onClick={() => {
                setTest(null);
                void run("clearKey", { provider: provider.id });
              }}
              className="ai-button ai-button--quiet"
            >
              {t("Remove key")}
            </button>
          ) : (
            <form
              className="ai-key-form"
              onSubmit={(e) => {
                e.preventDefault();
                void run("setKey", { provider: provider.id, key }).then(
                  (ok) => ok && setKey(""),
                );
              }}
            >
              <input
                type="password"
                autoComplete="off"
                spellCheck={false}
                placeholder={`${provider.keyPrefix ?? ""}…`}
                aria-label={`${provider.name} ${t("API key")}`}
                value={key}
                maxLength={256}
                onChange={(e) => setKey(e.target.value)}
              />
              <button className="ai-button" disabled={busy || !key.trim()}>
                {t("Save")}
              </button>
            </form>
          )}
        </div>
      )}

      <div className="ai-settings__row">
        <div>
          <strong>{t("Writing model")}</strong>
          <small>{t("Writes summaries, action items and coaching.")}</small>
        </div>
        <select
          aria-label={t("Writing model")}
          value={typedModel || editingModel ? "__other" : status.settings.model}
          disabled={busy}
          onChange={(e) => {
            if (e.target.value === "__other") {
              setCustom(typedModel ? status.settings.model : "");
              setEditingModel(true);
            } else {
              setEditingModel(false);
              void run("settings", { model: e.target.value });
            }
          }}
        >
          {provider.models.map((m) => (
            <option key={m.id} value={m.id}>
              {t(m.label)}
            </option>
          ))}
          <option value="__other">{t("Another model…")}</option>
        </select>
      </div>
      {(typedModel || editingModel) && (
        <form
          className="ai-settings__row ai-model-form"
          onSubmit={(e) => {
            e.preventDefault();
            void run("settings", { model: custom.trim() }).then(
              (ok) => ok && setEditingModel(false),
            );
          }}
        >
          <div>
            <strong>{t("Model name")}</strong>
            <small>
              {t("Type the model's name exactly as the service lists it.")}
            </small>
          </div>
          <span className="ai-key-form">
            <input
              spellCheck={false}
              autoComplete="off"
              maxLength={100}
              aria-label={t("Model name")}
              value={custom}
              onChange={(e) => setCustom(e.target.value)}
            />
            <button
              className="ai-button"
              disabled={
                busy ||
                !validModelName(custom.trim()) ||
                custom.trim() === status.settings.model
              }
            >
              {t("Save")}
            </button>
          </span>
        </form>
      )}
      <div className="ai-settings__row">
        <div>
          <strong>{t("Check the connection")}</strong>
          <small>
            {test ? (
              <span className={test.ok ? "ai-ok" : "ai-error"} role="status">
                {t(test.text)}
              </span>
            ) : (
              t("Sends a short made-up conversation to the service.")
            )}
          </small>
        </div>
        <button
          className="ai-button"
          disabled={busy || !status.hasKey}
          onClick={() => void check()}
        >
          {t("Test")}
        </button>
      </div>

      <div className="ai-settings__models">
        <strong>{t("Speech recognition (on this Mac)")}</strong>
        {!status.transcriptionAvailable && (
          <small className="ai-warning">
            {t("Transcription isn't included in this build of the app.")}
          </small>
        )}
        {status.models.map((model) => {
          const active = model.id === status.settings.whisperModel;
          const loading = download?.model === model.id;
          return (
            <div
              className={`ai-model ${active ? "is-active" : ""}`}
              key={model.id}
            >
              <label>
                <input
                  type="radio"
                  name="whisper-model"
                  checked={active}
                  disabled={busy}
                  onChange={() =>
                    void run("settings", { whisperModel: model.id })
                  }
                />
                {t(model.label)}
              </label>
              {loading && !download.error ? (
                <span className="ai-model__progress">
                  <progress value={download.received} max={download.total} />
                  {megabytes(download.received)} / {megabytes(download.total)}
                  <button
                    className="ai-button ai-button--quiet"
                    onClick={() => void run("cancelDownload")}
                  >
                    {t("Cancel")}
                  </button>
                </span>
              ) : model.installed ? (
                <span className="ai-model__state">
                  ✓ {t("Installed")}
                  <button
                    className="ai-button ai-button--quiet"
                    disabled={busy}
                    onClick={() =>
                      void run("deleteModel", { whisperModel: model.id })
                    }
                  >
                    {t("Delete")}
                  </button>
                </span>
              ) : (
                <button
                  className="ai-button"
                  disabled={
                    busy ||
                    (!!download && !download.error) ||
                    !status.transcriptionAvailable
                  }
                  onClick={() =>
                    void run("download", { whisperModel: model.id })
                  }
                >
                  {t("Download")}
                </button>
              )}
              {loading && download.error && (
                <small className="ai-error">{t(download.error)}</small>
              )}
            </div>
          );
        })}
      </div>

      <label className="ai-settings__row ai-toggle">
        <div>
          <strong>{t("Notes for every recorded call")}</strong>
          <small>
            {t("New recordings are transcribed and summarised automatically.")}
          </small>
        </div>
        <input
          type="checkbox"
          role="switch"
          checked={status.settings.autoNotes}
          disabled={busy}
          onChange={(e) =>
            void run("settings", { autoNotes: e.target.checked })
          }
        />
      </label>
      <label className="ai-settings__row ai-toggle">
        <div>
          <strong>{t("Record every call for AI notes")}</strong>
          <small>
            {t(
              "Recording starts when a call connects. Tell the other party: many places require their consent to record.",
            )}
          </small>
        </div>
        <input
          type="checkbox"
          role="switch"
          checked={status.settings.autoRecord}
          disabled={busy}
          onChange={(e) =>
            void run("settings", { autoRecord: e.target.checked })
          }
        />
      </label>
      <p className="ai-settings__note">
        {ready
          ? t("AI notes are ready.")
          : t(
              "Choose an AI service, add its key if it needs one, and download a speech model to turn on AI notes.",
            )}
      </p>
    </div>
  );
}
