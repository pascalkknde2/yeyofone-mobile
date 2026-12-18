import { useEffect, useRef, useState } from "react";
import { isTauri } from "@tauri-apps/api/core";
import { useLanguage } from "./i18n";
import { useAiStatus } from "./AiSettings";
import { MicRecorder } from "./audio";
import { clock, type Segment } from "./ai";
import {
  LANGUAGES,
  dictationText,
  exportTranscript,
  extensionOf,
  transcribeAudio,
  type ExportFormat,
} from "./transcription";
import "./ai.css";
import "./transcribe.css";

type Mode = "dictation" | "meeting";
type Phase = "idle" | "recording" | "transcribing";

/** The longest recording for each mode, in seconds. */
const LIMITS: Record<Mode, number> = { dictation: 10 * 60, meeting: 90 * 60 };
const AUTO_COPY = "yeyofone.dictationAutoCopy";
const LANGUAGE = "yeyofone.transcribeLanguage";

function message(e: unknown, fallback: string) {
  if (typeof e === "string" && e.length < 300) return e;
  if (e instanceof DOMException && e.name === "NotAllowedError")
    return "Microphone access was refused. Allow it in System Settings › Privacy & Security › Microphone.";
  if (e instanceof DOMException && e.name === "NotFoundError")
    return "No microphone was found.";
  return fallback;
}

/** Speech to text on this computer: dictation, meetings and audio or video files. */
export function Transcribe({ onSettings }: { onSettings: () => void }) {
  const { t } = useLanguage();
  const { status } = useAiStatus();
  const [mode, setMode] = useState<Mode>("dictation");
  const [phase, setPhase] = useState<Phase>("idle");
  const [seconds, setSeconds] = useState(0);
  const [loud, setLoud] = useState(0);
  const [language, setLanguage] = useState(
    () => localStorage.getItem(LANGUAGE) ?? "auto",
  );
  const [autoCopy, setAutoCopy] = useState(
    () => localStorage.getItem(AUTO_COPY) === "1",
  );
  const [segments, setSegments] = useState<Segment[] | null>(null);
  const [text, setText] = useState("");
  const [source, setSource] = useState("");
  const [error, setError] = useState("");
  const [note, setNote] = useState("");
  const recorder = useRef<MicRecorder | null>(null);
  const timer = useRef<ReturnType<typeof setInterval> | null>(null);

  const ready =
    !!status?.transcriptionAvailable &&
    !!status.models.find((m) => m.id === status.settings.whisperModel)
      ?.installed;
  const busy = phase !== "idle";

  useEffect(
    () => () => {
      if (timer.current) clearInterval(timer.current);
      // Leaving the page while recording releases the microphone and drops the audio.
      void recorder.current?.stop();
    },
    [],
  );

  function reset(next: Mode) {
    if (busy) return;
    setMode(next);
    setSegments(null);
    setText("");
    setSource("");
    setError("");
    setNote("");
  }

  async function run(
    audio: Uint8Array<ArrayBuffer>,
    extension: string,
    name: string,
  ) {
    setPhase("transcribing");
    setError("");
    setNote("");
    try {
      const done = await transcribeAudio(audio, extension, language);
      setSegments(done.segments);
      setSource(name);
      const joined = dictationText(done.segments);
      setText(joined);
      if (!joined) {
        setNote("No speech was found.");
      } else if (mode === "dictation" && autoCopy) {
        try {
          await navigator.clipboard.writeText(joined);
          setNote("Copied.");
        } catch {
          // Copying needs a click on some systems; the Copy button still works.
        }
      }
    } catch (e) {
      setError(message(e, "Transcription failed."));
    } finally {
      setPhase("idle");
    }
  }

  async function start() {
    setError("");
    setNote("");
    setSegments(null);
    setText("");
    const mic = new MicRecorder(setLoud, () => void stop(), LIMITS[mode]);
    recorder.current = mic;
    try {
      await mic.start();
    } catch (e) {
      recorder.current = null;
      setError(message(e, "The microphone couldn't start."));
      return;
    }
    setSeconds(0);
    setPhase("recording");
    timer.current = setInterval(() => setSeconds(mic.seconds), 250);
  }

  async function stop() {
    const mic = recorder.current;
    if (!mic) return;
    recorder.current = null;
    if (timer.current) clearInterval(timer.current);
    timer.current = null;
    setLoud(0);
    const { wav, seconds: length } = await mic.stop();
    if (length < 0.5) {
      setPhase("idle");
      setNote("That was too short to transcribe.");
      return;
    }
    await run(
      wav,
      "wav",
      mode === "dictation" ? t("Dictation") : t("Meeting recording"),
    );
  }

  async function chooseFile(file: File | undefined) {
    if (!file) return;
    setPhase("transcribing");
    try {
      const bytes = new Uint8Array(await file.arrayBuffer());
      await run(bytes, extensionOf(file.name), file.name.replace(/\.\w+$/, ""));
    } catch {
      setPhase("idle");
      setError("That file couldn't be read.");
    }
  }

  async function save(format: ExportFormat) {
    if (!segments) return;
    setError("");
    try {
      const file = await exportTranscript(
        segments,
        format,
        false,
        source || "transcript",
      );
      setNote(`${t("Saved to Downloads:")} ${file}`);
    } catch (e) {
      setError(message(e, "The file couldn't be saved."));
    }
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(text);
      setNote("Copied.");
    } catch {
      setError("Copying isn't available here. Select the text and copy it.");
    }
  }

  if (!isTauri()) {
    return (
      <section className="standalone transcribe">
        <h1>{t("Transcribe")}</h1>
        <p className="ai-insights__intro">
          {t("Transcription runs in the YeyoFone desktop app.")}
        </p>
      </section>
    );
  }

  const minutes = Math.floor(seconds / 60);
  const rest = String(Math.floor(seconds % 60)).padStart(2, "0");

  return (
    <section className="standalone transcribe">
      <h1>🎙 {t("Transcribe")}</h1>
      <p className="ai-insights__intro">
        {t(
          "Turn speech into text for dictation, meetings and subtitles. It runs on this computer: the audio is never uploaded.",
        )}
      </p>

      {status && !ready && (
        <div className="ai-callout">
          <p>{t("Download a speech model first.")}</p>
          <button className="ai-button" onClick={onSettings}>
            {t("Open AI settings")}
          </button>
        </div>
      )}
      {error && (
        <p className="ai-error" role="alert">
          {t(error)}
        </p>
      )}

      <div className="transcribe__tabs" role="tablist">
        {(["dictation", "meeting"] as const).map((value) => (
          <button
            key={value}
            role="tab"
            aria-selected={mode === value}
            className={mode === value ? "is-active" : ""}
            disabled={busy}
            onClick={() => reset(value)}
          >
            {t(value === "dictation" ? "Dictation" : "Meetings and files")}
          </button>
        ))}
      </div>

      <div className="transcribe__controls">
        {phase === "recording" ? (
          <button
            className="ai-button transcribe__record is-recording"
            onClick={() => void stop()}
          >
            ■ {t("Stop")} · {minutes}:{rest}
          </button>
        ) : (
          <button
            className="ai-button transcribe__record"
            disabled={!ready || busy}
            onClick={() => void start()}
          >
            ● {t(mode === "dictation" ? "Start dictating" : "Record a meeting")}
          </button>
        )}
        {mode === "meeting" && (
          <label
            className={`ai-button ai-button--quiet transcribe__file ${!ready || busy ? "is-disabled" : ""}`}
          >
            {t("Choose an audio or video file")}
            <input
              type="file"
              accept="audio/*,video/*,.wav,.mp3,.m4a,.mp4,.mov,.aac,.caf,.aiff,.flac"
              disabled={!ready || busy}
              onChange={(e) => {
                const file = e.target.files?.[0];
                e.target.value = "";
                void chooseFile(file);
              }}
            />
          </label>
        )}
        <label className="transcribe__language">
          <span>{t("Language")}</span>
          <select
            value={language}
            disabled={busy}
            onChange={(e) => {
              setLanguage(e.target.value);
              localStorage.setItem(LANGUAGE, e.target.value);
            }}
          >
            {LANGUAGES.map(([code, label]) => (
              <option key={code} value={code}>
                {code === "auto" ? t(label) : label}
              </option>
            ))}
          </select>
        </label>
        {mode === "dictation" && (
          <label className="transcribe__auto">
            <input
              type="checkbox"
              checked={autoCopy}
              onChange={(e) => {
                setAutoCopy(e.target.checked);
                localStorage.setItem(AUTO_COPY, e.target.checked ? "1" : "0");
              }}
            />
            {t("Copy the text when it's ready")}
          </label>
        )}
      </div>

      {phase === "recording" && (
        <div
          className="transcribe__meter"
          role="meter"
          aria-label={t("Microphone level")}
          aria-valuemin={0}
          aria-valuemax={100}
          aria-valuenow={Math.round(loud * 100)}
        >
          <i style={{ width: `${Math.round(loud * 100)}%` }} />
        </div>
      )}
      {phase === "transcribing" && (
        <p className="transcribe__working" role="status">
          {t(
            "Transcribing on this computer… long recordings can take a few minutes.",
          )}
        </p>
      )}
      {note && !error && (
        <p className="transcribe__note" role="status">
          {t(note)}
        </p>
      )}

      {segments && segments.length > 0 && mode === "dictation" && (
        <div className="transcribe__result">
          <textarea
            aria-label={t("Dictated text")}
            value={text}
            onChange={(e) => setText(e.target.value)}
            rows={8}
          />
          <div className="transcribe__actions">
            <button className="ai-button" onClick={() => void copy()}>
              {t("Copy")}
            </button>
            <button
              className="ai-button ai-button--quiet"
              onClick={() => void save("txt")}
            >
              {t("Save as text file")}
            </button>
          </div>
        </div>
      )}
      {segments && segments.length > 0 && mode === "meeting" && (
        <div className="transcribe__result">
          <div className="transcribe__actions">
            <strong>{source}</strong>
            <span className="transcribe__spacer" />
            {(
              [
                ["srt", "Subtitles (.srt)"],
                ["vtt", "Subtitles (.vtt)"],
                ["txt", "Text (.txt)"],
              ] as const
            ).map(([format, label]) => (
              <button
                key={format}
                className="ai-button ai-button--quiet"
                onClick={() => void save(format)}
              >
                {t(label)}
              </button>
            ))}
            <button className="ai-button" onClick={() => void copy()}>
              {t("Copy")}
            </button>
          </div>
          <ol className="ai-transcript">
            {segments.map((segment, i) => (
              <li key={i} className="ai-line ai-line--unknown">
                <span className="ai-line__who">
                  <time>{clock(segment.startMs)}</time>
                </span>
                <p>{segment.text}</p>
              </li>
            ))}
          </ol>
        </div>
      )}
    </section>
  );
}
