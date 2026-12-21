import {
  useEffect,
  useRef,
  useState,
  type CSSProperties,
  type FormEvent,
} from "react";
import {
  ConnectionQuality,
  Room,
  RoomEvent,
  Track,
  type Participant,
} from "livekit-client";
import { useLanguage } from "./i18n";
import { useCalls } from "./useCalls";
import { RoomGlyph } from "./ConferenceRoom";
import {
  chatReceived,
  chatText,
  clipNotes,
  NOTES_MAX,
  notesKey,
  handReceived,
  nameReceived,
  nameText,
  reactionReceived,
  REACTIONS,
  recordingName,
  shownName,
  CHAT_MAX,
  clock,
  colorOf,
  initialsOf,
  requestPass,
  validRoom,
} from "./meeting";
import { needsNativeShare, startNativeShare, type NativeShare } from "./nativeShare";
import { startRecorder, type MeetingRecorder } from "./meetingRecorder";
import "./meetings.css";

const cameraTrack = (who: Participant) => {
  const publication = who.getTrackPublication(Track.Source.Camera);
  return publication && !publication.isMuted ? publication.videoTrack : undefined;
};

/** What a person is sharing from their screen, if anything. */
const screenTrack = (who: Participant) =>
  who.getTrackPublication(Track.Source.ScreenShare)?.videoTrack;

const isMuted = (who: Participant) => {
  const publication = who.getTrackPublication(Track.Source.Microphone);
  return !publication || publication.isMuted;
};

/** A person's camera, filling the stage or a tile. */
function CameraView({ who, mirror }: { who: Participant; mirror: boolean }) {
  const element = useRef<HTMLVideoElement>(null);
  const track = cameraTrack(who);
  useEffect(() => {
    const video = element.current;
    if (!track || !video) return;
    track.attach(video);
    return () => void track.detach(video);
  }, [track]);
  if (!track) return null;
  return (
    <video
      ref={element}
      className={`room-video${mirror ? " is-mirrored" : ""}`}
      autoPlay
      playsInline
      muted
    />
  );
}

/** Someone's shared screen, shown whole on the stage. */
function ScreenView({ who }: { who: Participant }) {
  const element = useRef<HTMLVideoElement>(null);
  const track = screenTrack(who);
  useEffect(() => {
    const video = element.current;
    if (!track || !video) return;
    track.attach(video);
    return () => void track.detach(video);
  }, [track]);
  if (!track) return null;
  return (
    <video
      ref={element}
      className="room-video room-video--screen"
      autoPlay
      playsInline
      muted
    />
  );
}

/** The sound of one other person; it plays whether or not they are on the stage. */
function Sound({ who }: { who: Participant }) {
  const element = useRef<HTMLAudioElement>(null);
  const track = who.getTrackPublication(Track.Source.Microphone)?.audioTrack;
  useEffect(() => {
    const audio = element.current;
    if (!track || !audio) return;
    track.attach(audio);
    return () => void track.detach(audio);
  }, [track]);
  return <audio ref={element} autoPlay />;
}

function Avatar({
  who,
  name,
  className,
}: {
  who: Participant;
  name: string;
  className: string;
}) {
  return (
    <span
      className={className}
      style={{ "--participant-color": colorOf(who.identity) } as CSSProperties}
    >
      {initialsOf(name)}
    </span>
  );
}

const QUALITY: Record<string, { text: string; tone: string }> = {
  [ConnectionQuality.Excellent]: { text: "Connection: excellent", tone: "good" },
  [ConnectionQuality.Good]: { text: "Connection: good", tone: "good" },
  [ConnectionQuality.Poor]: { text: "Connection: poor", tone: "poor" },
  [ConnectionQuality.Lost]: { text: "Connection: lost", tone: "lost" },
};

export function Meetings({
  onClose,
  myName = "",
}: {
  onClose: () => void;
  myName?: string;
}) {
  const { t } = useLanguage();
  const dialog = useRef<HTMLDialogElement>(null);
  const [name, setName] = useState("");
  const [room, setRoom] = useState<Room | null>(null);
  const [joining, setJoining] = useState(false);
  const [error, setError] = useState("");
  const [, setVersion] = useState(0);
  const [pinned, setPinned] = useState<string | null>(null);
  // The side panel: the people in the room, or the chat.
  const [panel, setPanel] = useState<"people" | "chat" | null>(null);
  const panelOpen = panel !== null;
  const panelNow = useRef<"people" | "chat" | null>(null);
  panelNow.current = panel;
  const [messages, setMessages] = useState<
    { id: number; from: string; text: string; mine: boolean }[]
  >([]);
  const [unread, setUnread] = useState(0);
  const [draft, setDraft] = useState("");
  // Private notes for this room: kept on this device, never sent to anyone.
  const [view, setView] = useState<"meeting" | "notes">("meeting");
  const [notes, setNotes] = useState("");
  const [copied, setCopied] = useState(false);
  // Who has a hand up, by identity. Hands travel over the data channel like chat.
  const [hands, setHands] = useState<Set<string>>(new Set());
  const myHand = useRef(false);
  // Who we have already heard a name from; a new one gets our own name back, so a late joiner whose first announcement arrived too early is still seen.
  const heardFrom = useRef(new Set<string>());
  // Names people announced over the data channel, by identity; the PBX name is the fallback.
  const [names, setNames] = useState<Record<string, string>>({});
  const namesNow = useRef(names);
  namesNow.current = names;
  const myAnnounced = nameText(myName);
  const myAnnouncedNow = useRef<string | null>(null);
  myAnnouncedNow.current = myAnnounced;
  const nameOf = (who: Participant) =>
    shownName(
      who === room?.localParticipant ? (myAnnounced ?? undefined) : names[who.identity],
      who.name || "",
    );
  const [chatError, setChatError] = useState(false);
  const chatEnd = useRef<HTMLLIElement>(null);
  const [fullscreen, setFullscreen] = useState(false);
  const [seconds, setSeconds] = useState(0);
  const current = useRef<Room | null>(null);
  const closed = useRef(false);
  const lastSpeaker = useRef<string | null>(null);
  const native = useRef<NativeShare | null>(null);
  const [pop, setPop] = useState<"emoji" | "more" | null>(null);
  const [reactions, setReactions] = useState<
    { id: number; emoji: string; who: string }[]
  >([]);
  // Recording on this computer, and who else in the room is recording.
  const [recording, setRecording] = useState<number | null>(null);
  const [recSeconds, setRecSeconds] = useState(0);
  const [recorders, setRecorders] = useState<Set<string>>(new Set());
  const [notice, setNotice] = useState("");
  const recorder = useRef<MeetingRecorder | null>(null);
  const startingRecord = useRef(false);
  const recordingNow = useRef(false);
  recordingNow.current = recording !== null;
  const stageLabel = useRef("");
  useEffect(() => {
    closed.current = false;
    dialog.current?.showModal?.();
    // Leaving the screen always releases the camera and microphone.
    return () => {
      closed.current = true;
      native.current?.stop();
      void recorder.current?.stop().catch(() => {});
      recorder.current = null;
      void current.current?.disconnect();
    };
  }, []);
  // A phone call takes over the camera and microphone.
  const { rows: calls } = useCalls();
  const onCall = calls.some((call) => call.state !== "ended");
  useEffect(() => {
    if (onCall) leave();
  }, [onCall]);
  // How long you have been in the meeting.
  useEffect(() => {
    if (!room) return;
    const started = Date.now();
    setSeconds(0);
    const timer = setInterval(
      () => setSeconds((Date.now() - started) / 1000),
      1000,
    );
    return () => clearInterval(timer);
  }, [room]);
  // How long this computer has been recording.
  useEffect(() => {
    if (recording === null) return;
    setRecSeconds(0);
    const timer = setInterval(
      () => setRecSeconds((Date.now() - recording) / 1000),
      1000,
    );
    return () => clearInterval(timer);
  }, [recording]);
  useEffect(() => {
    const changed = () =>
      setFullscreen(document.fullscreenElement === dialog.current);
    document.addEventListener("fullscreenchange", changed);
    return () => document.removeEventListener("fullscreenchange", changed);
  }, []);

  function leave() {
    if (document.fullscreenElement === dialog.current)
      void document.exitFullscreen().catch(() => {});
    onClose();
  }

  async function toggleFullscreen() {
    try {
      if (document.fullscreenElement === dialog.current)
        await document.exitFullscreen();
      else if (fullscreen) setFullscreen(false);
      else if (dialog.current?.requestFullscreen)
        await dialog.current.requestFullscreen();
      else setFullscreen(true);
    } catch {
      setFullscreen((value) => !value);
    }
  }

  async function join(event: FormEvent) {
    event.preventDefault();
    if (!validRoom(name) || joining) return;
    setJoining(true);
    setError("");
    heardFrom.current = new Set();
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
      RoomEvent.ConnectionQualityChanged,
      RoomEvent.ConnectionStateChanged,
    ] as const)
      next.on(kind, changed);
    // Someone who joins late learns about a hand that is already up.
    next.on(RoomEvent.ParticipantConnected, () => {
      if (myAnnouncedNow.current)
        void next.localParticipant
          .publishData(new TextEncoder().encode(myAnnouncedNow.current), {
            reliable: true,
            topic: "name",
          })
          .catch(() => {});
      if (myHand.current)
        void next.localParticipant
          .publishData(new TextEncoder().encode("1"), {
            reliable: true,
            topic: "hand",
          })
          .catch(() => {});
      if (recordingNow.current)
        void next.localParticipant
          .publishData(new TextEncoder().encode("1"), {
            reliable: true,
            topic: "rec",
          })
          .catch(() => {});
    });
    // Whoever speaks from now on is part of the recording too.
    next.on(RoomEvent.TrackSubscribed, (track) => {
      if (track.kind === Track.Kind.Audio)
        recorder.current?.addAudio(track.mediaStreamTrack);
    });
    next.on(RoomEvent.LocalTrackPublished, (publication) => {
      if (publication.kind === Track.Kind.Audio && publication.track)
        recorder.current?.addAudio(publication.track.mediaStreamTrack);
    });
    next.on(RoomEvent.ParticipantDisconnected, (who) => {
      setNames((all) => {
        if (!(who.identity in all)) return all;
        const { [who.identity]: _gone, ...rest } = all;
        return rest;
      });
      setHands((all) => {
        if (!all.has(who.identity)) return all;
        const next = new Set(all);
        next.delete(who.identity);
        return next;
      });
      setRecorders((all) => {
        if (!all.has(who.identity)) return all;
        const next = new Set(all);
        next.delete(who.identity);
        return next;
      });
    });
    next.on(RoomEvent.ActiveSpeakersChanged, (speakers) => {
      // The stage follows the last other person who spoke.
      const other = speakers.find((who) => who !== next.localParticipant);
      if (other) lastSpeaker.current = other.identity;
      changed();
    });
    next.on(RoomEvent.DataReceived, (payload, from, _kind, topic) => {
      if (topic === "name") {
        const announced = nameReceived(payload);
        if (announced && from) {
          // A name shows the sender is listening, so a late joiner learns of a running recording.
          if (recordingNow.current)
            void next.localParticipant
              .publishData(new TextEncoder().encode("1"), {
                reliable: true,
                topic: "rec",
              })
              .catch(() => {});
          setNames((all) => ({ ...all, [from.identity]: announced }));
          if (!heardFrom.current.has(from.identity)) {
            heardFrom.current.add(from.identity);
            if (myAnnouncedNow.current)
              void next.localParticipant
                .publishData(new TextEncoder().encode(myAnnouncedNow.current), {
                  reliable: true,
                  topic: "name",
                })
                .catch(() => {});
          }
        }
        return;
      }
      if (topic === "hand") {
        const up = handReceived(payload);
        if (up === null || !from) return;
        setHands((all) => {
          const next = new Set(all);
          if (up) next.add(from.identity);
          else next.delete(from.identity);
          return next;
        });
        return;
      }
      if (topic === "rec") {
        const on = handReceived(payload);
        if (on === null || !from) return;
        setRecorders((all) => {
          const next = new Set(all);
          if (on) next.add(from.identity);
          else next.delete(from.identity);
          return next;
        });
        return;
      }
      if (topic === "react") {
        const emoji = reactionReceived(payload);
        if (emoji)
          showReaction(
            emoji,
            shownName(from ? namesNow.current[from.identity] : undefined, from?.name || "") || "Guest",
          );
        return;
      }
      if (topic !== "chat") return;
      const text = chatReceived(payload);
      if (!text) return;
      setMessages((all) =>
        [
          ...all,
          {
            id: Date.now() + Math.random(),
            from: shownName(from ? namesNow.current[from.identity] : undefined, from?.name || "") || "Guest",
            text,
            mine: false,
          },
        ].slice(-200),
      );
      if (panelNow.current !== "chat") setUnread((n) => n + 1);
    });
    next.on(RoomEvent.Disconnected, () => {
      if (current.current !== next) return;
      current.current = null;
      void stopRecording();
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
      if (myAnnouncedNow.current)
        void next.localParticipant
          .publishData(new TextEncoder().encode(myAnnouncedNow.current), {
            reliable: true,
            topic: "name",
          })
          .catch(() => {});
      try {
        setNotes(clipNotes(localStorage.getItem(notesKey(name)) ?? ""));
      } catch {
        setNotes("");
      }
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

  async function sendChat(event: FormEvent) {
    event.preventDefault();
    const text = chatText(draft);
    const me = room?.localParticipant;
    if (!text || !me) return;
    setChatError(false);
    try {
      await me.publishData(new TextEncoder().encode(text), {
        reliable: true,
        topic: "chat",
      });
      setMessages((all) =>
        [
          ...all,
          { id: Date.now() + Math.random(), from: "", text, mine: true },
        ].slice(-200),
      );
      setDraft("");
    } catch {
      setChatError(true);
    }
  }

  function writeNotes(text: string) {
    const clipped = clipNotes(text);
    setNotes(clipped);
    setCopied(false);
    try {
      localStorage.setItem(notesKey(name), clipped);
    } catch {
      /* A full or blocked store just means the notes are not kept. */
    }
  }

  async function copyNotes() {
    try {
      await navigator.clipboard.writeText(notes);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  }

  async function toggleShare() {
    const me = room?.localParticipant;
    if (!me) return;
    setError("");
    try {
      if (needsNativeShare()) {
        if (native.current) {
          native.current.stop();
          native.current = null;
          return;
        }
        const share = await startNativeShare();
        native.current = share;
        share.track.addEventListener("ended", () => {
          if (native.current === share) native.current = null;
          void me.unpublishTrack(share.track).finally(() => setVersion((v) => v + 1));
        });
        await me.publishTrack(share.track, {
          source: Track.Source.ScreenShare,
          name: "screen",
        });
      } else {
        await me.setScreenShareEnabled(!me.isScreenShareEnabled);
      }
    } catch {
      setError("Couldn't share your screen.");
    }
    setVersion((v) => v + 1);
  }

  /** Show a reaction floating over the stage for a few seconds. */
  function showReaction(emoji: string, who: string) {
    const id = Date.now() + Math.random();
    setReactions((all) => [...all.slice(-7), { id, emoji, who }]);
    setTimeout(() => setReactions((all) => all.filter((r) => r.id !== id)), 3500);
  }

  async function react(emoji: string) {
    setPop(null);
    showReaction(emoji, "");
    await current.current?.localParticipant
      .publishData(new TextEncoder().encode(emoji), {
        reliable: true,
        topic: "react",
      })
      .catch(() => {});
  }

  /** Record what this computer sees and hears; everyone in the room is told. */
  async function startRecording() {
    const live = current.current;
    if (!live || recorder.current || startingRecord.current) return;
    startingRecord.current = true;
    setPop(null);
    setNotice("");
    try {
      const audio = [live.localParticipant, ...live.remoteParticipants.values()]
        .map(
          (who) => who.getTrackPublication(Track.Source.Microphone)?.track?.mediaStreamTrack,
        )
        .filter((track): track is MediaStreamTrack => !!track);
      recorder.current = await startRecorder({
        name: recordingName(name, new Date()),
        stageVideo: () =>
          dialog.current?.querySelector<HTMLVideoElement>(".room-speaker video") ?? null,
        stageLabel: () => stageLabel.current,
        audio,
      });
      setRecording(Date.now());
      void live.localParticipant
        .publishData(new TextEncoder().encode("1"), { reliable: true, topic: "rec" })
        .catch(() => {});
    } catch {
      setError("Couldn't record this meeting.");
    } finally {
      startingRecord.current = false;
    }
  }

  async function stopRecording() {
    const active = recorder.current;
    if (!active) return;
    recorder.current = null;
    setRecording(null);
    void current.current?.localParticipant
      .publishData(new TextEncoder().encode("0"), { reliable: true, topic: "rec" })
      .catch(() => {});
    try {
      await active.stop();
      setNotice("Recording saved in your Downloads folder.");
    } catch {
      setError("Couldn't save the recording.");
    }
  }

  async function toggleHand() {
    const me = room?.localParticipant;
    if (!me) return;
    const up = !myHand.current;
    try {
      await me.publishData(new TextEncoder().encode(up ? "1" : "0"), {
        reliable: true,
        topic: "hand",
      });
      myHand.current = up;
      setHands((all) => {
        const next = new Set(all);
        if (up) next.add(me.identity);
        else next.delete(me.identity);
        return next;
      });
    } catch {
      setError("Couldn't raise your hand.");
    }
  }

  function showPanel(which: "people" | "chat") {
    setPanel(panel === which ? null : which);
    if (which === "chat" && panel !== "chat") setUnread(0);
  }

  // Keep the newest message in view.
  useEffect(() => {
    chatEnd.current?.scrollIntoView?.({ block: "end" });
  }, [messages, panel]);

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

  const me = room?.localParticipant;
  const others: Participant[] = room ? [...room.remoteParticipants.values()] : [];
  const people: Participant[] = me ? [me, ...others] : [];
  // On the stage: the person you picked, else whoever spoke last, else the first other person.
  const onStage =
    people.find((who) => who.identity === pinned) ??
    others.find((who) => screenTrack(who)) ??
    others.find((who) => who.identity === lastSpeaker.current) ??
    others[0] ??
    me;
  const quality = me ? QUALITY[me.connectionQuality] : undefined;
  const sharing = !!me?.isScreenShareEnabled;
  stageLabel.current = onStage
    ? `${nameOf(onStage) || "Guest"}${onStage === me ? " (You)" : ""}`
    : "";

  return (
    <dialog
      ref={dialog}
      className={`conference-dialog meeting-dialog${fullscreen ? " is-fullscreen" : ""}`}
      aria-label={t("Video meeting")}
      onCancel={(event) => {
        event.preventDefault();
        leave();
      }}
    >
      {room && me && onStage ? (
        <div className={`room ${panelOpen ? "" : "room--panel-hidden"}`}>
          <section className={`room-meeting${view === "notes" ? " is-notes" : ""}`}>
            <header className="room-header">
              <div className="room-title">
                <h2>{name.trim()}</h2>
                <span className="room-title__count">
                  <RoomGlyph name="people" size={16} />
                  {people.length} {t("Participants")}
                </span>
              </div>
              <div className="room-header-tools">
                <div className="room-tabs" role="group" aria-label={t("View")}>
                  <button
                    className={view === "notes" ? "selected" : ""}
                    aria-pressed={view === "notes"}
                    onClick={() => setView("notes")}
                  >
                    {t("Notes")}
                  </button>
                  <button
                    className={view === "meeting" ? "selected" : ""}
                    aria-pressed={view === "meeting"}
                    onClick={() => setView("meeting")}
                  >
                    {t("Meeting")}
                  </button>
                </div>
                <div className="room-header-actions">
                  <button
                    aria-label={t(fullscreen ? "Exit fullscreen" : "Fullscreen")}
                    title={t(fullscreen ? "Exit fullscreen" : "Fullscreen")}
                    aria-pressed={fullscreen}
                    onClick={() => void toggleFullscreen()}
                  >
                    <RoomGlyph name={fullscreen ? "shrink" : "expand"} size={20} />
                  </button>
                  <button
                    aria-label={t("Leave")}
                    title={t("Leave")}
                    onClick={leave}
                  >
                    <RoomGlyph name="close" size={20} />
                  </button>
                </div>
              </div>
            </header>

            {view === "notes" && (
              <div className="meeting-notes">
                <p>{t("Only you can see your notes. They stay on this device.")}</p>
                <textarea
                  autoFocus
                  value={notes}
                  maxLength={NOTES_MAX}
                  placeholder={t("Write your notes here")}
                  aria-label={t("Notes")}
                  onChange={(event) => writeNotes(event.target.value)}
                />
                <button disabled={!notes} onClick={() => void copyNotes()}>
                  {t(copied ? "Copied" : "Copy notes")}
                </button>
              </div>
            )}
            <div className="room-stage" onClick={() => setPop(null)}>
              <ul className="meeting-reactions" aria-live="polite">
                {reactions.map((r) => (
                  <li key={r.id}>
                    <span>{r.emoji}</span>
                    {r.who && <small>{r.who}</small>}
                  </li>
                ))}
              </ul>
              {sharing && (
                <p className="room-media-error meeting-sharing" role="status">
                  {t("You are sharing your screen")}
                  <button onClick={() => void toggleShare()}>
                    {t("Stop sharing")}
                  </button>
                </p>
              )}
              {recorders.size > 0 && (
                <p className="room-media-error meeting-recording" role="status">
                  <i aria-hidden="true" />
                  {t("Someone is recording this meeting")}
                </p>
              )}
              {notice && (
                <p className="room-media-error" role="status">
                  {t(notice)}
                  <button
                    aria-label={t("Dismiss notification")}
                    onClick={() => setNotice("")}
                  >
                    <RoomGlyph name="close" size={16} />
                  </button>
                </p>
              )}
              {error && (
                <p className="room-media-error" role="alert">
                  {t(error)}
                  <button
                    aria-label={t("Dismiss notification")}
                    onClick={() => setError("")}
                  >
                    <RoomGlyph name="close" size={16} />
                  </button>
                </p>
              )}
              <div
                className="room-speaker"
                style={
                  {
                    "--participant-color": colorOf(onStage.identity),
                  } as CSSProperties
                }
              >
                {screenTrack(onStage) && onStage !== me ? (
                  <ScreenView who={onStage} />
                ) : cameraTrack(onStage) ? (
                  <CameraView who={onStage} mirror={onStage === me} />
                ) : (
                  <Avatar who={onStage} name={nameOf(onStage)} className="room-speaker__avatar" />
                )}
                <span className="room-speaker__name">
                  {nameOf(onStage) || t("Guest")}
                  {onStage === me && ` (${t("You")})`}
                  {hands.has(onStage.identity) && " ✋"}
                </span>
              </div>
            </div>

            <div className="room-strip" aria-label={t("Participants")}>
              {people.map((who) => (
                <button
                  key={who.identity}
                  className="room-tile"
                  style={
                    { "--participant-color": colorOf(who.identity) } as CSSProperties
                  }
                  aria-label={`${t("Show on stage")}: ${nameOf(who) || t("Guest")}`}
                  aria-pressed={who === onStage}
                  onClick={() =>
                    setPinned(pinned === who.identity ? null : who.identity)
                  }
                >
                  {cameraTrack(who) ? (
                    <CameraView who={who} mirror={who === me} />
                  ) : (
                    <Avatar who={who} name={nameOf(who)} className="room-tile__avatar" />
                  )}
                  <span className="room-tile__name">
                    {who === me
                      ? myAnnounced
                        ? `${nameOf(who)} (${t("You")})`
                        : t("You")
                      : nameOf(who) || t("Guest")}
                  </span>
                  <span className="room-tile__badges">
                    {screenTrack(who) && (
                      <i className="room-badge" title={t("Share screen")}>
                        <RoomGlyph name="share" size={14} />
                      </i>
                    )}
                    {hands.has(who.identity) && (
                      <i
                        className="room-badge room-badge--hand"
                        title={t("Hand raised")}
                      >
                        <RoomGlyph name="hand" size={14} />
                      </i>
                    )}
                    {isMuted(who) ? (
                      <i className="room-badge room-badge--muted">
                        <RoomGlyph name="mic-off" size={14} />
                      </i>
                    ) : (
                      who.isSpeaking && (
                        <i className="room-badge">
                          <RoomGlyph name="speaking" size={14} />
                        </i>
                      )
                    )}
                  </span>
                </button>
              ))}
            </div>
            <div hidden>
              {others.map((who) => (
                <Sound key={who.identity} who={who} />
              ))}
            </div>

            <div className="room-controls meeting-controls">
              <div className="room-control-buttons">
                <button
                  aria-pressed={!me.isMicrophoneEnabled}
                  className={me.isMicrophoneEnabled ? "" : "is-off"}
                  aria-label={t(me.isMicrophoneEnabled ? "Mute" : "Unmute")}
                  title={t(me.isMicrophoneEnabled ? "Mute" : "Unmute")}
                  onClick={() => void toggle("microphone")}
                >
                  <RoomGlyph name={me.isMicrophoneEnabled ? "mic" : "mic-off"} />
                </button>
                <button
                  aria-pressed={!me.isCameraEnabled}
                  className={me.isCameraEnabled ? "" : "is-off"}
                  aria-label={t(me.isCameraEnabled ? "Camera off" : "Camera on")}
                  title={t(me.isCameraEnabled ? "Camera off" : "Camera on")}
                  onClick={() => void toggle("camera")}
                >
                  <RoomGlyph name={me.isCameraEnabled ? "video" : "video-off"} />
                </button>
                <span className="room-control-sep" aria-hidden="true" />
                <button
                  aria-pressed={panel === "people"}
                  className={`has-count is-people${panel === "people" ? " is-on" : ""}`}
                  aria-label={t("Participants")}
                  title={t("Participants")}
                  aria-expanded={panel === "people"}
                  onClick={() => showPanel("people")}
                >
                  <RoomGlyph name="people" />
                  <b>{people.length}</b>
                </button>
                <button
                  aria-pressed={panel === "chat"}
                  className={`is-chat ${unread > 0 ? "has-count " : ""}${panel === "chat" ? "is-on" : ""}`}
                  aria-label={t("Chat")}
                  title={t("Chat")}
                  aria-expanded={panel === "chat"}
                  onClick={() => showPanel("chat")}
                >
                  <RoomGlyph name="chat" />
                  {unread > 0 && <b>{unread}</b>}
                </button>
                <span className="meeting-pop">
                  <button
                    className={pop === "emoji" ? "is-on" : ""}
                    aria-label={t("Reactions")}
                    title={t("Reactions")}
                    aria-expanded={pop === "emoji"}
                    onClick={() => setPop(pop === "emoji" ? null : "emoji")}
                  >
                    <RoomGlyph name="smile" />
                  </button>
                  {pop === "emoji" && (
                    <div className="meeting-pop__menu meeting-pop__emoji" role="menu">
                      {REACTIONS.map((emoji) => (
                        <button
                          key={emoji}
                          role="menuitem"
                          aria-label={emoji}
                          onClick={() => void react(emoji)}
                        >
                          {emoji}
                        </button>
                      ))}
                    </div>
                  )}
                </span>
                <button
                  aria-pressed={hands.has(me.identity)}
                  className={hands.has(me.identity) ? "is-on" : ""}
                  aria-label={t(hands.has(me.identity) ? "Lower hand" : "Raise hand")}
                  title={t(hands.has(me.identity) ? "Lower hand" : "Raise hand")}
                  onClick={() => void toggleHand()}
                >
                  <RoomGlyph name="hand" />
                </button>
                <button
                  className="is-soon"
                  disabled
                  aria-label={t("AI assistant (coming soon)")}
                  title={t("AI assistant (coming soon)")}
                >
                  <RoomGlyph name="sparkles" />
                </button>
                {recording === null ? (
                  <button
                    className="is-record"
                    aria-label={t("Record")}
                    title={t("Record")}
                    onClick={() => void startRecording()}
                  >
                    <RoomGlyph name="record" />
                  </button>
                ) : (
                  <button
                    className="is-record is-on"
                    aria-label={t("Stop recording")}
                    title={t("Stop recording")}
                    onClick={() => void stopRecording()}
                  >
                    <RoomGlyph name="stop" />
                  </button>
                )}
                <span className="meeting-pop">
                  <button
                    className={pop === "more" ? "is-on" : ""}
                    aria-label={t("More")}
                    title={t("More")}
                    aria-expanded={pop === "more"}
                    onClick={() => setPop(pop === "more" ? null : "more")}
                  >
                    <RoomGlyph name="more" />
                  </button>
                  {pop === "more" && (
                    <div className="meeting-pop__menu" role="menu">
                      <button
                        role="menuitem"
                        onClick={() => {
                          setPop(null);
                          void toggleShare();
                        }}
                      >
                        <RoomGlyph name="share" size={18} />
                        {t(sharing ? "Stop sharing" : "Share screen")}
                      </button>
                      <button
                        role="menuitem"
                        onClick={() => {
                          setPop(null);
                          setView("notes");
                        }}
                      >
                        <RoomGlyph name="agenda" size={18} />
                        {t("Notes")}
                      </button>
                      <button
                        role="menuitem"
                        onClick={() => {
                          setPop(null);
                          void toggleFullscreen();
                        }}
                      >
                        <RoomGlyph name={fullscreen ? "shrink" : "expand"} size={18} />
                        {t(fullscreen ? "Exit fullscreen" : "Fullscreen")}
                      </button>
                    </div>
                  )}
                </span>
                {quality && (
                  <span
                    className={`room-signal ${quality.tone}`}
                    role="img"
                    aria-label={t(quality.text)}
                    title={t(quality.text)}
                  >
                    <RoomGlyph name="signal" />
                  </span>
                )}
                <span className="room-control-sep" aria-hidden="true" />
                {recording !== null && (
                  <span
                    className="meeting-rec"
                    role="timer"
                    aria-label={t("Recording time")}
                  >
                    <i aria-hidden="true" />
                    {clock(recSeconds)}
                  </span>
                )}
                <span
                  className="room-timer"
                  role="timer"
                  aria-label={t("Call duration")}
                >
                  {clock(seconds)}
                </span>
                <button
                  className="room-leave"
                  aria-label={t("Leave")}
                  title={t("Leave")}
                  onClick={leave}
                >
                  <RoomGlyph name="close" />
                </button>
              </div>
            </div>
          </section>

          {panelOpen && (
            <aside className="room-panel">
              <div className="room-panel__tabs">
                <button
                  className={panel === "people" ? "selected" : ""}
                  aria-pressed={panel === "people"}
                  onClick={() => setPanel("people")}
                >
                  {t("Participants")}
                  <span>{people.length}</span>
                </button>
                <button
                  className={panel === "chat" ? "selected" : ""}
                  aria-pressed={panel === "chat"}
                  onClick={() => {
                    setPanel("chat");
                    setUnread(0);
                  }}
                >
                  {t("Chat")}
                </button>
              </div>
              {panel === "people" ? (
                <div className="room-panel__body">
                  <ul className="room-roster">
                    {people.map((who) => (
                      <li key={who.identity}>
                        <Avatar who={who} name={nameOf(who)} className="room-roster__avatar" />
                        <div>
                          <strong>
                            {nameOf(who) || t("Guest")}
                            {who === me && ` (${t("You")})`}
                          </strong>
                          <small>
                            {hands.has(who.identity)
                              ? t("Hand raised")
                              : isMuted(who)
                                ? t("Muted")
                                : ""}
                          </small>
                        </div>
                        {who.isSpeaking && (
                          <span
                            className="room-roster__action is-speaking"
                            title={t("Speaking")}
                          >
                            <RoomGlyph name="speaking" size={16} />
                          </span>
                        )}
                      </li>
                    ))}
                  </ul>
                </div>
              ) : (
                <div className="meeting-chat">
                  <ul className="meeting-chat__list" aria-live="polite">
                    {messages.length === 0 && (
                      <li className="meeting-chat__empty">
                        {t(
                          "Nobody has written yet. Messages last only as long as the meeting.",
                        )}
                      </li>
                    )}
                    {messages.map((message) => (
                      <li
                        key={message.id}
                        className={message.mine ? "is-mine" : ""}
                      >
                        <small>{message.mine ? t("You") : message.from}</small>
                        <p>{message.text}</p>
                      </li>
                    ))}
                    <li ref={chatEnd} aria-hidden="true" />
                  </ul>
                  {chatError && (
                    <p className="meeting-error" role="alert">
                      {t("Couldn't send the message.")}
                    </p>
                  )}
                  <form
                    className="meeting-chat__form"
                    onSubmit={(event) => void sendChat(event)}
                  >
                    <input
                      value={draft}
                      maxLength={CHAT_MAX}
                      placeholder={t("Write a message")}
                      aria-label={t("Write a message")}
                      onChange={(event) => setDraft(event.target.value)}
                    />
                    <button type="submit" disabled={!chatText(draft)}>
                      {t("Send")}
                    </button>
                  </form>
                </div>
              )}
            </aside>
          )}
        </div>
      ) : (
        <div className="meeting-join">
          <button
            type="button"
            className="meeting-join__close"
            aria-label={t("Close")}
            title={t("Close")}
            onClick={leave}
          >
            <RoomGlyph name="close" size={20} />
          </button>
          <form onSubmit={(event) => void join(event)}>
            <h2>{t("Video meeting")}</h2>
            <label>
              {t("Room name")}
              <input
                autoFocus
                value={name}
                maxLength={40}
                onChange={(event) => setName(event.target.value)}
              />
            </label>
            <p>
              {t(
                "Everyone on your phone system who types the same name joins the same room.",
              )}
            </p>
            {error && (
              <p className="meeting-error" role="alert">
                {t(error)}
              </p>
            )}
            <button type="submit" disabled={!validRoom(name) || joining}>
              {t(joining ? "Joining…" : "Join")}
            </button>
          </form>
        </div>
      )}
    </dialog>
  );
}
