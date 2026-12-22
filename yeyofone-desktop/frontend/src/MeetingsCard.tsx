import { useState } from "react";
import { useLanguage } from "./i18n";
import {
  meetingLink,
  upcoming,
  whenText,
  type ScheduledMeeting,
} from "./meeting";
import { useMeetings } from "./useMeetings";

/** How the meeting window should open. */
/** `join` is a room to enter at once, from a tapped invitation link. */
export type MeetingStart = {
  tab?: "new" | "upcoming";
  later?: boolean;
  join?: string;
};

const SHOWN = 3;

/** The home page's meetings card: what is coming up, and ways to start or schedule one. */
export function MeetingsCardView({
  list,
  failed,
  loading,
  copied,
  onOpen,
  onCopy,
}: {
  list: ScheduledMeeting[];
  failed: boolean;
  loading: boolean;
  copied: string | null;
  onOpen: (start: MeetingStart) => void;
  onCopy: (room: string) => void;
}) {
  const { t, language } = useLanguage();
  return (
    <section className="ws-meetings" aria-label={t("Meetings")}>
      <div className="ws-meetings__head">
        <div>
          <h2>{t("Meetings")}</h2>
          <p>
            {t(
              "Start a video meeting, or plan one and invite your colleagues.",
            )}
          </p>
        </div>
        <div className="ws-meetings__actions">
          <button
            type="button"
            className="ws-meetings__secondary"
            onClick={() => onOpen({ tab: "new", later: true })}
          >
            {t("Schedule")}
          </button>
          <button
            type="button"
            className="ws-meetings__primary"
            onClick={() => onOpen({ tab: "new" })}
          >
            {t("Start a meeting")}
          </button>
        </div>
      </div>
      {loading ? null : failed ? (
        <p className="ws-note">
          {t("Upcoming meetings need the latest phone system add-on.")}
        </p>
      ) : list.length === 0 ? (
        <p className="ws-note">{t("No meetings coming up.")}</p>
      ) : (
        <>
          <ul className="ws-meetings__list">
            {list.slice(0, SHOWN).map((m) => (
              <li key={m.id}>
                <div>
                  <strong>{m.title}</strong>
                  <span>
                    {m.start === 0
                      ? t("Happening now")
                      : whenText(m.start, language)}
                    {" · "}
                    {m.mine ? t("You host") : m.host || m.hostExtension}
                  </span>
                </div>
                <button
                  type="button"
                  className="ws-meetings__secondary"
                  onClick={() => onCopy(m.room)}
                >
                  {copied === m.room ? t("Copied") : t("Copy link")}
                </button>
                <button
                  type="button"
                  className="ws-meetings__primary"
                  onClick={() => onOpen({ tab: "upcoming" })}
                >
                  {t("Join")}
                </button>
              </li>
            ))}
          </ul>
          {list.length > SHOWN && (
            <button
              type="button"
              className="ws-link"
              onClick={() => onOpen({ tab: "upcoming" })}
            >
              {t("See all meetings")} ({list.length})
            </button>
          )}
        </>
      )}
    </section>
  );
}

export function MeetingsCard({
  onOpen,
}: {
  onOpen: (start: MeetingStart) => void;
}) {
  const { meetings, failed } = useMeetings();
  const [copied, setCopied] = useState<string | null>(null);
  async function copy(room: string) {
    try {
      await navigator.clipboard.writeText(meetingLink(room));
      setCopied(room);
      setTimeout(() => setCopied((now) => (now === room ? null : now)), 2000);
    } catch {
      setCopied(null);
    }
  }
  return (
    <MeetingsCardView
      list={upcoming(meetings ?? [], Math.floor(Date.now() / 1000))}
      failed={failed}
      loading={meetings === null && !failed}
      copied={copied}
      onOpen={onOpen}
      onCopy={(room) => void copy(room)}
    />
  );
}
