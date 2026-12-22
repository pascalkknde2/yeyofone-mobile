import { useEffect, useMemo, useRef, useState } from "react";
import { RoomGlyph } from "./ConferenceRoom";
import type { MeetingStart } from "./MeetingsCard";
import { useLanguage } from "./i18n";
import { pbxCommand } from "./pbx";
import {
  colorOf,
  initialsOf,
  invitationText,
  loadMeetingPage,
  meetingLink,
  newRoom,
  nextHour,
  parseColleagues,
  parseMeetings,
  roomFromLink,
  startEpoch,
  upcoming,
  validEmail,
  whenText,
  type Colleague,
  type ScheduledMeeting,
} from "./meeting";

export type JoinOptions = { camera: boolean; mic: boolean };

function Avatar({
  id,
  name,
  size = 44,
}: {
  id: string;
  name: string;
  size?: number;
}) {
  return (
    <span
      className="setup-avatar"
      style={{
        width: size,
        height: size,
        background: colorOf(id),
        fontSize: size * 0.38,
      }}
      aria-hidden="true"
    >
      {initialsOf(name || id)}
    </span>
  );
}

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    return false;
  }
}

/** The window before a meeting: a camera preview, colleagues to invite, a time, and the link. */
export function MeetingSetup({
  myName,
  initial = {},
  onJoin,
  onClose,
  onFullscreen,
  error,
  joining,
}: {
  myName: string;
  initial?: MeetingStart;
  onJoin: (room: string, options: JoinOptions) => void;
  onClose: () => void;
  onFullscreen: () => void;
  error: string;
  joining: boolean;
}) {
  const { t, language } = useLanguage();
  const [tab, setTab] = useState<"new" | "upcoming">(initial.tab ?? "new");
  const [title, setTitle] = useState("");
  // The room is chosen once, so a link that was copied keeps working.
  const [room] = useState(() => newRoom("meeting"));
  const [, setLinkReady] = useState(false);
  useEffect(() => {
    void loadMeetingPage().then(() => setLinkReady(true));
  }, []);
  const [camera, setCamera] = useState(true);
  const [mic, setMic] = useState(true);
  const [preview, setPreview] = useState<"loading" | "on" | "off" | "blocked">(
    "loading",
  );
  const video = useRef<HTMLVideoElement>(null);
  const stream = useRef<MediaStream | null>(null);

  const [colleagues, setColleagues] = useState<Colleague[] | null>(null);
  const [colleaguesFailed, setColleaguesFailed] = useState(false);
  const [filter, setFilter] = useState("");
  const [picked, setPicked] = useState<string[]>([]);
  const [email, setEmail] = useState("");
  const [guests, setGuests] = useState<string[]>([]);
  const [emailError, setEmailError] = useState(false);
  const [when, setWhen] = useState<"now" | "later">(
    initial.later ? "later" : "now",
  );
  const [at, setAt] = useState(() => nextHour(new Date()));
  const [message, setMessage] = useState("");
  const [problem, setProblem] = useState("");
  const [busy, setBusy] = useState(false);

  const [meetings, setMeetings] = useState<ScheduledMeeting[] | null>(null);
  const [meetingsFailed, setMeetingsFailed] = useState(false);
  const [joinText, setJoinText] = useState("");

  function stopPreview() {
    stream.current?.getTracks().forEach((track) => track.stop());
    stream.current = null;
    if (video.current) video.current.srcObject = null;
  }

  // The preview follows the camera button and is always released when this window goes away.
  useEffect(() => {
    let cancelled = false;
    if (!camera) {
      stopPreview();
      setPreview("off");
      return;
    }
    setPreview("loading");
    navigator.mediaDevices
      ?.getUserMedia({ video: { width: 1280, height: 720 }, audio: false })
      .then((media) => {
        if (cancelled)
          return media.getTracks().forEach((track) => track.stop());
        stream.current = media;
        if (video.current) video.current.srcObject = media;
        setPreview("on");
      })
      .catch(() => !cancelled && setPreview("blocked"));
    return () => {
      cancelled = true;
      stopPreview();
    };
  }, [camera]);

  useEffect(() => {
    pbxCommand("colleagues")
      .then((data) => setColleagues(parseColleagues(data)))
      .catch(() => setColleaguesFailed(true));
  }, []);

  function loadMeetings() {
    setMeetingsFailed(false);
    pbxCommand("meetings")
      .then((data) => setMeetings(parseMeetings(data)))
      .catch(() => setMeetingsFailed(true));
  }
  useEffect(loadMeetings, []);

  const shown = useMemo(() => {
    const needle = filter.trim().toLowerCase();
    return (colleagues ?? []).filter(
      (c) =>
        !needle || `${c.name} ${c.extension}`.toLowerCase().includes(needle),
    );
  }, [colleagues, filter]);
  const nameOf = (extension: string) =>
    colleagues?.find((c) => c.extension === extension)?.name || extension;
  const invitedCount = picked.length + guests.length;
  const effectiveTitle = title.trim() || t("Meeting");
  const startAt = when === "later" ? startEpoch(at) : 0;
  const laterOk =
    when === "now" ||
    (startAt !== null && startAt * 1000 > Date.now() - 60_000);

  function toggle(extension: string) {
    setPicked((all) =>
      all.includes(extension)
        ? all.filter((e) => e !== extension)
        : [...all, extension],
    );
  }

  function addEmail() {
    const value = email.trim();
    if (!value) return;
    if (!validEmail(value)) return setEmailError(true);
    setEmailError(false);
    setGuests((all) =>
      all.includes(value) || all.length >= 20 ? all : [...all, value],
    );
    setEmail("");
  }

  /** Saves the meeting on the PBX so invited colleagues see it; returns it, or null on failure. */
  async function save() {
    setProblem("");
    try {
      const saved = parseMeetings([
        await pbxCommand("meetingSave", {
          title: effectiveTitle,
          room,
          start: startAt ?? 0,
          invited: picked,
          guests,
        }),
      ]);
      return saved[0] ?? null;
    } catch {
      setProblem(
        "Couldn't save the meeting. Your phone system's add-on may need to be updated.",
      );
      return null;
    }
  }

  async function sendInvites() {
    if (busy || !laterOk || (when === "now" && invitedCount === 0)) return;
    setBusy(true);
    setMessage("");
    const saved = await save();
    if (saved) {
      const text = invitationText(
        { title: effectiveTitle, room, start: startAt ?? 0 },
        myName,
        startAt ? whenText(startAt, language) : "",
      );
      const copied = await copy(text);
      setMessage(
        guests.length > 0 && copied
          ? "Saved. Colleagues see it under Upcoming. The invitation is copied: paste it into an email to the others."
          : "Saved. Colleagues see it under Upcoming.",
      );
      loadMeetings();
    }
    setBusy(false);
  }

  async function start() {
    if (busy || joining) return;
    setBusy(true);
    if (invitedCount > 0) {
      // Colleagues you picked see a meeting that is happening now.
      const saved = await save();
      if (!saved) return setBusy(false);
    }
    stopPreview();
    setBusy(false);
    onJoin(room, { camera, mic });
  }

  async function copyLink() {
    setMessage(
      (await copy(meetingLink(room)))
        ? "Invitation link copied."
        : "Couldn't copy the link.",
    );
  }

  function joinExisting(
    target: string,
    options: JoinOptions = { camera, mic },
  ) {
    stopPreview();
    onJoin(target, options);
  }

  async function remove(id: string) {
    try {
      await pbxCommand("meetingDelete", { id });
      setMeetings((all) => (all ?? []).filter((m) => m.id !== id));
    } catch {
      setProblem("Couldn't delete the meeting.");
    }
  }

  const list = upcoming(meetings ?? [], Math.floor(Date.now() / 1000));
  const joinRoom = roomFromLink(joinText);

  return (
    <div className="meeting-setup">
      <button
        type="button"
        className="meeting-join__close"
        aria-label={t("Close")}
        title={t("Close")}
        onClick={onClose}
      >
        <RoomGlyph name="close" size={20} />
      </button>
      <section className="setup-left">
        <h2>{t("Set up your meeting room")}</h2>
        <p>{t("Turn your camera and microphone on or off before you join.")}</p>
        <div className="setup-preview">
          <video
            ref={video}
            autoPlay
            muted
            playsInline
            aria-label={t("Camera preview")}
            hidden={preview !== "on"}
          />
          {preview !== "on" && (
            <div className="setup-preview__off">
              <Avatar id={myName || "me"} name={myName || "Me"} size={96} />
              <span>
                {preview === "blocked"
                  ? t("Allow camera access to see yourself here.")
                  : preview === "loading"
                    ? t("Starting the camera…")
                    : t("Camera is off")}
              </span>
            </div>
          )}
        </div>
        <div className="setup-controls">
          <button
            type="button"
            className={camera ? "" : "is-off"}
            aria-pressed={camera}
            aria-label={t(camera ? "Camera off" : "Camera on")}
            title={t(camera ? "Camera off" : "Camera on")}
            onClick={() => setCamera((v) => !v)}
          >
            <RoomGlyph name={camera ? "video" : "video-off"} size={20} />
          </button>
          <button
            type="button"
            className={mic ? "" : "is-off"}
            aria-pressed={mic}
            aria-label={t(mic ? "Mute" : "Unmute")}
            title={t(mic ? "Mute" : "Unmute")}
            onClick={() => setMic((v) => !v)}
          >
            <RoomGlyph name={mic ? "mic" : "mic-off"} size={20} />
          </button>
          <button
            type="button"
            aria-label={t("Fullscreen")}
            title={t("Fullscreen")}
            onClick={onFullscreen}
          >
            <RoomGlyph name="expand" size={20} />
          </button>
        </div>
        <button
          type="button"
          className="setup-copy"
          onClick={() => void copyLink()}
        >
          {t("Copy invitation link")}
        </button>
        <code className="setup-link">{meetingLink(room)}</code>
      </section>

      <section className="setup-right">
        <div className="setup-tabs" role="tablist">
          <button
            type="button"
            role="tab"
            aria-selected={tab === "new"}
            onClick={() => setTab("new")}
          >
            {t("New meeting")}
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === "upcoming"}
            onClick={() => setTab("upcoming")}
          >
            {t("Upcoming")}
            {list.length > 0 && <b>{list.length}</b>}
          </button>
        </div>

        {tab === "new" ? (
          <div className="setup-scroll">
            <label className="setup-field">
              <span>{t("Meeting title")}</span>
              <input
                value={title}
                maxLength={60}
                placeholder={t("Weekly sync")}
                onChange={(e) => setTitle(e.target.value)}
              />
            </label>

            <div className="setup-when">
              <span>{t("When")}</span>
              <div className="setup-segment" role="group">
                <button
                  type="button"
                  aria-pressed={when === "now"}
                  onClick={() => setWhen("now")}
                >
                  {t("Now")}
                </button>
                <button
                  type="button"
                  aria-pressed={when === "later"}
                  onClick={() => setWhen("later")}
                >
                  {t("Later")}
                </button>
              </div>
              {when === "later" && (
                <input
                  type="datetime-local"
                  value={at}
                  min={nextHour(new Date(Date.now() - 3600_000))}
                  aria-label={t("Date and time")}
                  onChange={(e) => setAt(e.target.value)}
                />
              )}
            </div>
            {!laterOk && (
              <p className="setup-note is-error">
                {t("Pick a time that has not passed.")}
              </p>
            )}

            <h3>{t("Invite your colleagues")}</h3>
            {colleaguesFailed ? (
              <p className="setup-note">
                {t(
                  "Your colleagues appear here once the phone system's add-on is updated.",
                )}
              </p>
            ) : colleagues === null ? (
              <p className="setup-note">{t("Loading…")}</p>
            ) : colleagues.length === 0 ? (
              <p className="setup-note">
                {t("No other extensions on your phone system yet.")}
              </p>
            ) : (
              <>
                {colleagues.length > 10 && (
                  <input
                    className="setup-filter"
                    value={filter}
                    placeholder={t("Search colleagues")}
                    aria-label={t("Search colleagues")}
                    onChange={(e) => setFilter(e.target.value)}
                  />
                )}
                <ul className="setup-people">
                  {shown.map((c) => (
                    <li key={c.extension}>
                      <button
                        type="button"
                        aria-pressed={picked.includes(c.extension)}
                        onClick={() => toggle(c.extension)}
                      >
                        <Avatar id={c.extension} name={c.name || c.extension} />
                        <span>{c.name || c.extension}</span>
                        <small>{c.extension}</small>
                        {picked.includes(c.extension) && (
                          <i aria-hidden="true">✓</i>
                        )}
                      </button>
                    </li>
                  ))}
                </ul>
              </>
            )}

            <div className="setup-or">
              <span>{t("OR")}</span>
            </div>
            <h3>{t("Invite by email")}</h3>
            <form
              className="setup-email"
              onSubmit={(e) => {
                e.preventDefault();
                addEmail();
              }}
            >
              <input
                type="email"
                value={email}
                placeholder={t("teammate's email")}
                aria-label={t("teammate's email")}
                aria-invalid={emailError}
                onChange={(e) => {
                  setEmail(e.target.value);
                  setEmailError(false);
                }}
              />
              <button type="submit">{t("Add")}</button>
            </form>
            {emailError && (
              <p className="setup-note is-error">
                {t("That does not look like an email address.")}
              </p>
            )}

            <h3>
              {t("Invited")} ({invitedCount})
            </h3>
            <ul className="setup-chips">
              {picked.map((extension) => (
                <li key={extension}>
                  {nameOf(extension)}
                  <button
                    type="button"
                    aria-label={`${t("Remove")} ${nameOf(extension)}`}
                    onClick={() => toggle(extension)}
                  >
                    ×
                  </button>
                </li>
              ))}
              {guests.map((guest) => (
                <li key={guest}>
                  {guest}
                  <button
                    type="button"
                    aria-label={`${t("Remove")} ${guest}`}
                    onClick={() =>
                      setGuests((all) => all.filter((g) => g !== guest))
                    }
                  >
                    ×
                  </button>
                </li>
              ))}
              {invitedCount === 0 && (
                <li className="is-empty">{t("Nobody invited yet.")}</li>
              )}
            </ul>
          </div>
        ) : (
          <div className="setup-scroll">
            <label className="setup-field">
              <span>{t("Join with a link or room name")}</span>
              <span className="setup-email">
                <input
                  value={joinText}
                  placeholder="yeyofone://meeting/…"
                  onChange={(e) => setJoinText(e.target.value)}
                />
                <button
                  type="button"
                  disabled={!joinRoom || joining}
                  onClick={() => joinRoom && joinExisting(joinRoom)}
                >
                  {t("Join")}
                </button>
              </span>
            </label>
            <h3>{t("Upcoming meetings")}</h3>
            {meetingsFailed ? (
              <p className="setup-note">
                {t(
                  "Couldn't load meetings. Your phone system's add-on may need to be updated.",
                )}{" "}
                <button
                  type="button"
                  className="setup-linkbutton"
                  onClick={loadMeetings}
                >
                  {t("Try again")}
                </button>
              </p>
            ) : meetings === null ? (
              <p className="setup-note">{t("Loading…")}</p>
            ) : list.length === 0 ? (
              <p className="setup-note">{t("No meetings coming up.")}</p>
            ) : (
              <ul className="setup-upcoming">
                {list.map((m) => (
                  <li key={m.id}>
                    <div>
                      <strong>{m.title}</strong>
                      <span>
                        {m.start === 0
                          ? t("Happening now")
                          : whenText(m.start, language)}
                        {" · "}
                        {m.mine ? t("You host") : m.host || m.hostExtension}
                        {" · "}
                        {m.invited.length + m.guests.length + 1} {t("people")}
                      </span>
                    </div>
                    <button
                      type="button"
                      className="is-primary"
                      disabled={joining}
                      onClick={() => joinExisting(m.room)}
                    >
                      {t("Join")}
                    </button>
                    <button
                      type="button"
                      onClick={async () =>
                        setMessage(
                          (await copy(meetingLink(m.room)))
                            ? "Invitation link copied."
                            : "Couldn't copy the link.",
                        )
                      }
                    >
                      {t("Copy link")}
                    </button>
                    {m.mine && (
                      <button type="button" onClick={() => void remove(m.id)}>
                        {t("Delete")}
                      </button>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}

        <div className="setup-status" aria-live="polite">
          {(error || problem) && (
            <p className="setup-note is-error" role="alert">
              {t(error || problem)}
            </p>
          )}
          {message && !error && !problem && (
            <p className="setup-note">{t(message)}</p>
          )}
        </div>
        {tab === "new" && (
          <div className="setup-actions">
            <button type="button" onClick={onClose}>
              {t("Discard")}
            </button>
            <button
              type="button"
              disabled={
                busy || !laterOk || (when === "now" && invitedCount === 0)
              }
              onClick={() => void sendInvites()}
            >
              {t(when === "later" ? "Schedule and invite" : "Send invites")}
            </button>
            <button
              type="button"
              className="is-primary"
              disabled={busy || joining || when === "later"}
              onClick={() => void start()}
            >
              {t(joining ? "Joining…" : "Start a meeting")} →
            </button>
          </div>
        )}
      </section>
    </div>
  );
}
