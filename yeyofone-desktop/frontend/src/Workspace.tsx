import { useMemo, useState } from "react";
import { useLanguage } from "./i18n";
import { useCallHistory } from "./useCallHistory";
import { useAccounts, type Account } from "./useAccounts";
import { accountName as displayName } from "./accountName";
import {
  computeStats,
  isAnswered,
  isMissed,
  talkTime,
  type Period,
  type Stats,
} from "./callStats";
import type { HistoryEntry } from "./recentCalls";
import { callTime } from "./calls";
import { contactNameFor, shownParty } from "./contactStore";
import { MeetingsCard, type MeetingStart } from "./MeetingsCard";
import "./workspace.css";

const PERIODS: [Period, string][] = [
  ["today", "Today"],
  ["week", "This week"],
  ["lastWeek", "Last week"],
  ["month", "This month"],
];

function useStats(rows: HistoryEntry[], period: Period) {
  // Recomputed when the history changes, and at least when the minute changes.
  const minute = Math.floor(Date.now() / 60_000);
  return useMemo(
    () => computeStats(rows, period, new Date()),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [rows, period, minute],
  );
}

function PeriodPicker({
  period,
  onChange,
  stats,
}: {
  period: Period;
  onChange: (period: Period) => void;
  stats: Stats;
}) {
  const { t, language } = useLanguage();
  const day = new Intl.DateTimeFormat(language, {
    day: "2-digit",
    month: "long",
  });
  const first = new Date(stats.range.start);
  const last = new Date(stats.range.end - 1);
  return (
    <div className="filters">
      <select
        aria-label={t("Period")}
        value={period}
        onChange={(e) => onChange(e.target.value as Period)}
      >
        {PERIODS.map(([value, label]) => (
          <option key={value} value={value}>
            {t(label)}
          </option>
        ))}
      </select>
      <span>
        {period === "today"
          ? day.format(first)
          : `${day.format(first)} – ${day.format(last)}`}
      </span>
    </div>
  );
}

function Card({
  label,
  value,
  note,
}: {
  label: string;
  value: string;
  note?: string;
}) {
  const { t } = useLanguage();
  return (
    <div className="ws-card">
      <small>{t(label)}</small>
      <strong>{value}</strong>
      {note && <span>{note}</span>}
    </div>
  );
}

function Bars({ stats, period }: { stats: Stats; period: Period }) {
  const { t, language } = useLanguage();
  const peak = Math.max(1, ...stats.buckets.map((b) => b.total));
  const hour = new Intl.DateTimeFormat(language, { hour: "2-digit" });
  const weekday = new Intl.DateTimeFormat(language, { weekday: "short" });
  const dayOfMonth = new Intl.DateTimeFormat(language, { day: "numeric" });
  const label = (start: number) =>
    period === "today"
      ? hour.format(start)
      : period === "month"
        ? dayOfMonth.format(start)
        : weekday.format(start);
  const every = period === "today" ? 3 : period === "month" ? 5 : 1;
  return (
    <figure className="ws-bars">
      <figcaption>
        {t(period === "today" ? "Calls per hour" : "Calls per day")}
      </figcaption>
      <div
        className="ws-bars__plot"
        role="img"
        aria-label={`${t("Calls")}: ${stats.total}`}
      >
        {stats.buckets.map((bucket) => (
          <div
            key={bucket.start}
            className="ws-bars__column"
            title={`${label(bucket.start)}: ${bucket.total} ${t("Calls").toLowerCase()}, ${bucket.answered} ${t("Answered").toLowerCase()}`}
          >
            <span
              className="ws-bars__total"
              style={{ height: `${(bucket.total / peak) * 100}%` }}
            >
              <i
                style={{
                  height: bucket.total
                    ? `${(bucket.answered / bucket.total) * 100}%`
                    : 0,
                }}
              />
            </span>
          </div>
        ))}
      </div>
      <div className="ws-bars__axis" aria-hidden="true">
        {stats.buckets.map((bucket, i) => (
          <span key={bucket.start}>
            {i % every === 0 ? label(bucket.start) : ""}
          </span>
        ))}
      </div>
      <p className="ws-legend">
        <i className="ws-legend__answered" /> {t("Answered")}
        <i className="ws-legend__other" /> {t("Not answered")}
      </p>
    </figure>
  );
}

function percent(rate: number | null) {
  return rate === null ? "—" : `${(rate * 100).toFixed(1)}%`;
}

function Empty({
  hasAccount,
  onDial,
  onSettings,
}: {
  hasAccount: boolean;
  onDial: () => void;
  onSettings: () => void;
}) {
  const { t } = useLanguage();
  return (
    <div className="ws-empty">
      <h2>{t("No calls yet")}</h2>
      <p>
        {t(
          hasAccount
            ? "Calls you make and receive will show up here."
            : "Add your phone account in Settings, then make your first call.",
        )}
      </p>
      <button
        type="button"
        className="ws-button"
        onClick={hasAccount ? onDial : onSettings}
      >
        {t(hasAccount ? "Make a call" : "Open Settings")}
      </button>
    </div>
  );
}

function outcome(row: HistoryEntry) {
  if (row.state !== "ended") return "In progress";
  if (isAnswered(row))
    return row.direction === "incoming" ? "Answered" : "Connected";
  if (isMissed(row)) return "Missed";
  if (row.reason === "declined") return "Declined";
  return "Not connected";
}

export function PersonalOverview({
  search,
  onDial,
  onHistory,
  onSettings,
  onMeeting,
}: {
  search: string;
  onDial: () => void;
  onHistory: () => void;
  onSettings: () => void;
  onMeeting: (start: MeetingStart) => void;
}) {
  const { t, language } = useLanguage();
  const { rows, loading, error } = useCallHistory();
  const { accounts } = useAccounts();
  const [period, setPeriod] = useState<Period>("week");
  const stats = useStats(rows, period);
  const query = search.trim().toLowerCase();
  const recent = [...rows]
    .sort((a, b) => b.startedAtMs - a.startedAtMs)
    .filter(
      (r) =>
        !query ||
        `${r.remoteParty} ${contactNameFor(r.remoteParty) ?? ""}`
          .toLowerCase()
          .includes(query),
    )
    .slice(0, 8);
  const time = new Intl.DateTimeFormat(language, {
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  });
  return (
    <div className="ws-page">
      <div className="section-heading">
        <h1>{t("Overview")}</h1>
        <PeriodPicker period={period} onChange={setPeriod} stats={stats} />
      </div>
      <MeetingsCard onOpen={onMeeting} />
      {error && (
        <p className="ws-alert" role="alert">
          {t("Call history is temporarily unavailable.")}
        </p>
      )}
      {!loading && rows.length === 0 ? (
        <Empty
          hasAccount={accounts.some((a) => a.enabled)}
          onDial={onDial}
          onSettings={onSettings}
        />
      ) : (
        <>
          <div className="ws-cards">
            <Card label="Calls" value={String(stats.total)} />
            <Card
              label="Answered"
              value={String(stats.answered)}
              note={`${t("Answer rate")} ${percent(stats.answerRate)}`}
            />
            <Card label="Missed" value={String(stats.missed)} />
            <Card
              label="Talk time"
              value={talkTime(stats.talkSeconds)}
              note={`${t("Average")} ${talkTime(stats.averageSeconds)}`}
            />
          </div>
          <Bars stats={stats} period={period} />
          <section className="ws-recent">
            <div className="section-heading">
              <h2>{t("Recent calls")}</h2>
              <button type="button" className="ws-link" onClick={onHistory}>
                {t("Open call history")}
              </button>
            </div>
            {recent.length === 0 ? (
              <p className="ws-note">{t("No calls match your search.")}</p>
            ) : (
              <ul>
                {recent.map((row) => (
                  <li key={row.id}>
                    <span
                      className={`ws-dir ws-dir--${row.direction}`}
                      aria-label={t(
                        row.direction === "incoming" ? "Incoming" : "Outgoing",
                      )}
                    >
                      {row.direction === "incoming" ? "↙" : "↗"}
                    </span>
                    <strong>
                      {shownParty(row.remoteParty) || t("Unknown caller")}
                    </strong>
                    <span>{t(outcome(row))}</span>
                    <span>
                      {row.durationSeconds > 0
                        ? callTime(row.durationSeconds)
                        : ""}
                    </span>
                    <time dateTime={new Date(row.startedAtMs).toISOString()}>
                      {time.format(row.startedAtMs)}
                    </time>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </>
      )}
    </div>
  );
}

function accountName(accounts: Account[], id: string) {
  const account = accounts.find((a) => a.id === id);
  return account ? displayName(account) : id;
}

export function PersonalStatistics({
  onDial,
  onSettings,
}: {
  onDial: () => void;
  onSettings: () => void;
}) {
  const { t } = useLanguage();
  const { rows, loading, error } = useCallHistory();
  const { accounts } = useAccounts();
  const [period, setPeriod] = useState<Period>("week");
  const stats = useStats(rows, period);
  return (
    <div className="ws-page">
      <div className="section-heading">
        <h1>{t("Statistics")}</h1>
        <PeriodPicker period={period} onChange={setPeriod} stats={stats} />
      </div>
      {error && (
        <p className="ws-alert" role="alert">
          {t("Call history is temporarily unavailable.")}
        </p>
      )}
      {!loading && rows.length === 0 ? (
        <Empty
          hasAccount={accounts.some((a) => a.enabled)}
          onDial={onDial}
          onSettings={onSettings}
        />
      ) : (
        <>
          <div className="ws-cards">
            <Card label="Incoming" value={String(stats.incoming)} />
            <Card label="Outgoing" value={String(stats.outgoing)} />
            <Card label="Answer rate" value={percent(stats.answerRate)} />
            <Card label="Average call" value={talkTime(stats.averageSeconds)} />
          </div>
          <Bars stats={stats} period={period} />
          <section className="ws-recent">
            <div className="section-heading">
              <h2>{t("By account")}</h2>
            </div>
            {stats.accounts.length === 0 ? (
              <p className="ws-note">{t("No calls in this period.")}</p>
            ) : (
              <table className="ws-table">
                <thead>
                  <tr>
                    <th>{t("Account")}</th>
                    <th>{t("Calls")}</th>
                    <th>{t("Answered")}</th>
                  </tr>
                </thead>
                <tbody>
                  {stats.accounts.map((a) => (
                    <tr key={a.accountId}>
                      <td>{accountName(accounts, a.accountId)}</td>
                      <td>{a.total}</td>
                      <td>{a.answered}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
          <p className="ws-note">
            {t(
              "Team totals appear here once a phone system report is connected.",
            )}
          </p>
        </>
      )}
    </div>
  );
}
