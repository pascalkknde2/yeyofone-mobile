import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  Room,
  RoomEvent,
  Track,
  type Participant,
} from "livekit-client";
import { useLanguage } from "./i18n";
import { useCalls } from "./useCalls";
import { requestPass, validRoom } from "./meeting";
import "./meetings.css";

/** One person's tile: their camera if it's on, and (for others) their sound. */
function Tile({ who, self }: { who: Participant; self: boolean }) {
  const { t } = useLanguage();
  const video = useRef<HTMLVideoElement>(null);
  const audio = useRef<HTMLAudioElement>(null);
  const camera = who.getTrackPublication(Track.Source.Camera);
  const microphone = who.getTrackPublication(Track.Source.Microphone);
  const picture = camera && !camera.isMuted ? camera.videoTrack : undefined;
  const sound = self ? undefined : microphone?.audioTrack;
  useEffect(() => {
    const element = video.current;
    if (!picture || !element) return;
    picture.attach(element);
    return () => void picture.detach(element);
  }, [picture]);
  useEffect(() => {
    const element = audio.current;
    if (!sound || !element) return;
    sound.attach(element);
    return () => void sound.detach(element);
  }, [sound]);
  const name = who.name || t("Guest");
  return (
    <li className={who.isSpeaking ? "meeting-tile speaking" : "meeting-tile"}>
      {picture ? (
        <video
          ref={video}
          className={self ? "mirrored" : ""}
          autoPlay
          playsInline
          muted
        />
      ) : (
        <span className="meeting-initial" aria-hidden="true">
          {name.slice(0, 1).toUpperCase()}
        </span>
      )}
      {!self && <audio ref={audio} autoPlay />}
      <span className="meeting-name">
        {name}
        {self && ` (${t("You")})`}
        {(!microphone || microphone.isMuted) && ` · ${t("Muted")}`}
      </span>
    </li>
  );
}

export function Meetings({ onClose }: { onClose: () => void }) {
  const { t } = useLanguage();
  const dialog = useRef<HTMLDialogElement>(null);
  const [name, setName] = useState("");
  const [room, setRoom] = useState<Room | null>(null);
  const [joining, setJoining] = useState(false);
  const [error, setError] = useState("");
  const [, setVersion] = useState(0);
  const current = useRef<Room | null>(null);
  const closed = useRef(false);
  useEffect(() => {
    closed.current = false;
    dialog.current?.showModal?.();
    // Leaving the screen always releases the camera and microphone.
    return () => {
      closed.current = true;
      void current.current?.disconnect();
    };
  }, []);
  // A phone call takes over the camera and microphone.
  const { rows: calls } = useCalls();
  const onCall = calls.some((call) => call.state !== "ended");
  useEffect(() => {
    if (onCall) onClose();
  }, [onCall]);

  async function join(event: FormEvent) {
    event.preventDefault();
    if (!validRoom(name) || joining) return;
    setJoining(true);
    setError("");
    const next = new Room({ adaptiveStream: true, dynacast: true });
    current.current = next;
    const changed = () => setVersion((v) => v + 1);
    for (const kind of [
      RoomEvent.ParticipantConnected,
      RoomEvent.ParticipantDisconnected,
      RoomEvent.TrackSubscribed,
      RoomEvent.TrackUnsubscribed,
      RoomEvent.TrackMuted,
      RoomEvent.TrackUnmuted,
      RoomEvent.LocalTrackPublished,
      RoomEvent.LocalTrackUnpublished,
      RoomEvent.ActiveSpeakersChanged,
      RoomEvent.ConnectionStateChanged,
    ] as const)
      next.on(kind, changed);
    next.on(RoomEvent.Disconnected, () => {
      if (current.current !== next) return;
      current.current = null;
      if (closed.current) return;
      setRoom(null);
      setError("You left the meeting.");
    });
    try {
      const pass = await requestPass(name);
      if (closed.current) return;
      await next.connect(pass.url, pass.token);
      if (closed.current) return void next.disconnect();
      setRoom(next);
      // Join even without a camera or microphone, and say which one failed.
      try {
        await next.localParticipant.setMicrophoneEnabled(true);
        await next.localParticipant.setCameraEnabled(true);
      } catch {
        setError("Allow camera and microphone access to be seen and heard.");
      }
      changed();
    } catch (reason) {
      current.current = null;
      void next.disconnect();
      setError(
        typeof reason === "string"
          ? reason
          : reason instanceof Error
            ? reason.message
            : "Couldn't join the meeting.",
      );
    } finally {
      setJoining(false);
    }
  }

  async function toggle(device: "camera" | "microphone") {
    const me = room?.localParticipant;
    if (!me) return;
    setError("");
    try {
      if (device === "camera")
        await me.setCameraEnabled(!me.isCameraEnabled);
      else await me.setMicrophoneEnabled(!me.isMicrophoneEnabled);
    } catch {
      setError("Allow camera and microphone access to be seen and heard.");
    }
    setVersion((v) => v + 1);
  }

  const people: Participant[] = room
    ? [room.localParticipant, ...room.remoteParticipants.values()]
    : [];
  return (
    <dialog
      ref={dialog}
      className="meeting"
      aria-label={t("Video meeting")}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      <header>
        <h2>{room ? name.trim() : t("Video meeting")}</h2>
        <button type="button" onClick={onClose}>
          {t("Close")}
        </button>
      </header>
      {error && (
        <p className="meeting-error" role="alert">
          {t(error)}
        </p>
      )}
      {room ? (
        <>
          <ul className="meeting-grid">
            {people.map((who, index) => (
              <Tile key={who.identity || index} who={who} self={index === 0} />
            ))}
          </ul>
          <footer>
            <button
              type="button"
              aria-pressed={!room.localParticipant.isMicrophoneEnabled}
              onClick={() => void toggle("microphone")}
            >
              {t(room.localParticipant.isMicrophoneEnabled ? "Mute" : "Unmute")}
            </button>
            <button
              type="button"
              aria-pressed={!room.localParticipant.isCameraEnabled}
              onClick={() => void toggle("camera")}
            >
              {t(
                room.localParticipant.isCameraEnabled
                  ? "Camera off"
                  : "Camera on",
              )}
            </button>
            <button type="button" className="leave" onClick={onClose}>
              {t("Leave")}
            </button>
          </footer>
        </>
      ) : (
        <form onSubmit={(event) => void join(event)}>
          <label>
            {t("Room name")}
            <input
              autoFocus
              value={name}
              maxLength={40}
              onChange={(event) => setName(event.target.value)}
            />
          </label>
          <p>{t("Everyone on your phone system who types the same name joins the same room.")}</p>
          <button type="submit" disabled={!validRoom(name) || joining}>
            {t(joining ? "Joining…" : "Join")}
          </button>
        </form>
      )}
    </dialog>
  );
}
