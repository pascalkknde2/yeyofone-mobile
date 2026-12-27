import { Accounts } from "./Accounts";
import { RecordingCloudSettings } from "./RecordingCloudSettings";
import { NativeStatus } from "./NativeStatus";
import { useTheme } from "./theme";
import { useLanguage, LanguageProvider, LanguageSelector } from "./i18n";
import { useEffect, useState, type ReactNode } from "react";
import { invoke, isTauri } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { createRoot } from "react-dom/client";
import "@fontsource-variable/inter";
import "./theme-colors.css";
import "./style.css";
import "./sidebar.css";
import { Dialer } from "./Dialer";
import { CallBar, type CallTool } from "./CallBar";
import { IncomingCall } from "./IncomingCall";
import { QuitGuard } from "./QuitGuard";
import { ContactsPage, OperatorsUnavailable } from "./Contacts";
import { LaunchAtLogin } from "./LaunchAtLogin";
import { ConferenceHost } from "./ConferenceHost";
import { HandoffBanner } from "./HandoffBanner";
import { CallHistory } from "./CallHistory";
import { Voicemail } from "./Voicemail";
import { Meetings } from "./Meetings";
import type { MeetingStart } from "./MeetingsCard";
import { AiInsights } from "./AiInsights";
import { AiSettings } from "./AiSettings";
import { Transcribe } from "./Transcribe";
import { AutoRecorder } from "./AutoRecorder";
import { LiveCalls } from "./LiveCalls";
import { PhoneSystem, type PhoneTab } from "./PhoneSystem";
import { PbxSettings } from "./PbxSettings";
import { PersonalOverview, PersonalStatistics } from "./Workspace";
import { useAccounts } from "./useAccounts";
import {
  CallWaitingSettings,
  useApplyCallWaiting,
} from "./CallWaitingSettings";
import { SetupTest } from "./SetupTest";
import { ChatPage } from "./ChatPage";
import { useChat, useChatReceiver } from "./chatStore";
import { DiagnosticsSettings } from "./DiagnosticsSettings";
import {
  AudioDeviceSettings,
  useApplyAudioDevices,
} from "./AudioDeviceSettings";
import {
  CallingFeatures,
  initialRoutingPreview,
  type CallingFeature,
} from "./CallingFeatures";
import logoUrl from "./assets/yeyofone-logo.svg";
// Last, so it wins over the per-screen sheets (including those the imports above pull in).
import "./platform.css";

type IconName =
  | "chat"
  | "grid"
  | "chart"
  | "settings"
  | "users"
  | "phone"
  | "play"
  | "pause"
  | "voicemail"
  | "video"
  | "mail"
  | "smartphone"
  | "search"
  | "sun"
  | "moon"
  | "monitor"
  | "bell"
  | "download"
  | "arrow"
  | "conference"
  | "sparkles"
  | "mic"
  | "headphones";
// Icon paths from Lucide (https://lucide.dev, ISC License); see LICENSES-THIRD-PARTY.md.
function Icon({ name, size = 20 }: { name: IconName; size?: number }) {
  const paths: Record<IconName, ReactNode> = {
    chat: <path d="M21 12a8 8 0 0 1-8 8H4l2-3a8 8 0 1 1 15-5Z" />,
    grid: (
      <>
        <rect width="7" height="7" x="3" y="3" rx="1" />
        <rect width="7" height="7" x="14" y="3" rx="1" />
        <rect width="7" height="7" x="14" y="14" rx="1" />
        <rect width="7" height="7" x="3" y="14" rx="1" />
      </>
    ),
    chart: (
      <>
        <path d="M3 3v18h18" />
        <path d="M18 17V9" />
        <path d="M13 17V5" />
        <path d="M8 17v-3" />
      </>
    ),
    settings: (
      <>
        <path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z" />
        <circle cx="12" cy="12" r="3" />
      </>
    ),
    users: (
      <>
        <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
        <circle cx="9" cy="7" r="4" />
        <path d="M22 21v-2a4 4 0 0 0-3-3.87" />
        <path d="M16 3.13a4 4 0 0 1 0 7.75" />
      </>
    ),
    phone: (
      <path d="M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z" />
    ),
    play: <polygon points="6 3 20 12 6 21 6 3" />,
    pause: (
      <>
        <rect x="14" y="4" width="4" height="16" rx="1" />
        <rect x="6" y="4" width="4" height="16" rx="1" />
      </>
    ),
    voicemail: (
      <>
        <circle cx="6" cy="12" r="4" />
        <circle cx="18" cy="12" r="4" />
        <line x1="6" x2="18" y1="16" y2="16" />
      </>
    ),
    video: (
      <>
        <path d="m22 8-6 4 6 4V8Z" />
        <rect x="2" y="6" width="14" height="12" rx="2" ry="2" />
      </>
    ),
    headphones: (
      <path d="M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3" />
    ),
    mic: (
      <>
        <path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z" />
        <path d="M19 10v2a7 7 0 0 1-14 0v-2" />
        <line x1="12" x2="12" y1="19" y2="22" />
      </>
    ),
    sparkles: (
      <>
        <path d="M9.94 15.5A2 2 0 0 0 8.5 14.06l-6.14-1.58a.5.5 0 0 1 0-.96L8.5 9.94A2 2 0 0 0 9.94 8.5l1.58-6.14a.5.5 0 0 1 .96 0L14.06 8.5A2 2 0 0 0 15.5 9.94l6.14 1.58a.5.5 0 0 1 0 .96L15.5 14.06a2 2 0 0 0-1.44 1.44l-1.58 6.14a.5.5 0 0 1-.96 0Z" />
        <path d="M20 3v4" />
        <path d="M22 5h-4" />
      </>
    ),
    conference: (
      <>
        <path d="m22 8-6 4 6 4V8Z" />
        <rect x="2" y="6" width="14" height="12" rx="2" ry="2" />
      </>
    ),
    mail: (
      <>
        <rect width="20" height="16" x="2" y="4" rx="2" />
        <path d="m22 7-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 7" />
      </>
    ),
    smartphone: (
      <>
        <rect width="14" height="20" x="5" y="2" rx="2" ry="2" />
        <path d="M12 18h.01" />
      </>
    ),
    sun: (
      <>
        <circle cx="12" cy="12" r="4" />
        <path d="M12 2v2" />
        <path d="M12 20v2" />
        <path d="m4.93 4.93 1.41 1.41" />
        <path d="m17.66 17.66 1.41 1.41" />
        <path d="M2 12h2" />
        <path d="M20 12h2" />
        <path d="m6.34 17.66-1.41 1.41" />
        <path d="m19.07 4.93-1.41 1.41" />
      </>
    ),
    moon: <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />,
    monitor: (
      <>
        <rect width="20" height="14" x="2" y="3" rx="2" />
        <line x1="8" x2="16" y1="21" y2="21" />
        <line x1="12" x2="12" y1="17" y2="21" />
      </>
    ),
    search: (
      <>
        <circle cx="11" cy="11" r="8" />
        <path d="m21 21-4.3-4.3" />
      </>
    ),
    bell: (
      <>
        <path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9" />
        <path d="M10.3 21a1.94 1.94 0 0 0 3.4 0" />
      </>
    ),
    download: (
      <>
        <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
        <polyline points="7 10 12 15 17 10" />
        <line x1="12" x2="12" y1="15" y2="3" />
      </>
    ),
    arrow: (
      <>
        <path d="M5 12h14" />
        <path d="m12 5 7 7-7 7" />
      </>
    ),
  };
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.75"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      {paths[name]}
    </svg>
  );
}
const people = [
  { name: "Sarah Ndio", role: "Team lead", initials: "SN", color: "#e8dff4" },
  { name: "Alex Morgan", role: "Operator", initials: "AM", color: "#d9e9ed" },
  { name: "Maya Wilson", role: "Operator", initials: "MW", color: "#f7ddd2" },
  { name: "Daniel Evans", role: "Operator", initials: "DE", color: "#e3ebd6" },
];
const records = Array.from({ length: 10 }, (_, i) => ({
  id: i,
  person: people[i % 4]!,
  time: ["18:57", "18:41", "18:37", "18:25", "18:21"][i % 5]!,
  number: `+44 7700 900${String(i + 10).padStart(3, "0")}`,
  duration: ["05:12", "03:24", "02:17", "01:33", "04:25"][i % 5]!,
  incoming: i % 3 !== 0,
}));
const groups = [
  {
    name: "Sales enquiries",
    calls: 124,
    answered: 120,
    color: "#57b6ee",
    trend: [91, 87, 91, 91, 83, 92, 91],
  },
  {
    name: "Website enquiries",
    calls: 356,
    answered: 343,
    color: "#add979",
    trend: [62, 72, 81, 66, 64, 77, 86],
  },
  {
    name: "Customer support",
    calls: 207,
    answered: 168,
    color: "#f7bc3f",
    trend: [76, 57, 77, 81, 59, 73, 68],
  },
  {
    name: "Priority accounts",
    calls: 401,
    answered: 289,
    color: "#ee0864",
    trend: [37, 28, 40, 34, 29, 37, 55],
  },
];
function Avatar({
  person,
  online = false,
}: {
  person: (typeof people)[number];
  online?: boolean;
}) {
  return (
    <span className="avatar" style={{ background: person.color }}>
      {person.initials}
      {online && <i />}
    </span>
  );
}
function TrendChart({
  hourly = false,
  visible = groups.map((g) => g.name),
}: {
  hourly?: boolean;
  visible?: string[];
}) {
  const { t } = useLanguage();
  const labels = hourly
    ? ["08:00", "10:00", "12:00", "14:00", "16:00", "18:00", "20:00"]
    : ["04.07", "05.07", "06.07", "07.07", "08.07", "09.07", "10.07"];
  const lines = hourly
    ? [
        {
          name: "Call volume",
          color: "#ee0864",
          trend: [22, 42, 61, 80, 35, 20, 52],
        },
      ]
    : groups.filter((g) => visible.includes(g.name));
  const coords = (values: number[]) =>
    values.map((v, i) => `${45 + i * 74},${165 - v * 1.45}`).join(" ");
  return (
    <svg
      className="trend-chart"
      viewBox="0 0 520 200"
      role="img"
      aria-label={
        hourly
          ? "Sample call volume throughout the day"
          : "Sample weekly answer rates by team"
      }
    >
      <defs>
        <linearGradient
          id={hourly ? "hourFill" : "weekFill"}
          x1="0"
          y1="0"
          x2="0"
          y2="1"
        >
          <stop
            offset="0%"
            style={{ stopColor: "var(--chart-area)" }}
            stopOpacity=".65"
          />
          <stop
            offset="100%"
            style={{ stopColor: "var(--chart-area)" }}
            stopOpacity=".2"
          />
        </linearGradient>
      </defs>
      {[25, 70, 115, 160].map((y) => (
        <line
          key={y}
          x1="45"
          x2="489"
          y1={y}
          y2={y}
          style={{ stroke: "var(--chart-grid)" }}
        />
      ))}
      {lines.map((line) => (
        <g key={line.name}>
          <polygon
            points={`45,165 ${coords(line.trend)} 489,165`}
            fill={`url(#${hourly ? "hourFill" : "weekFill"})`}
          />
          <polyline
            points={coords(line.trend)}
            fill="none"
            stroke={line.color}
            strokeWidth="2"
            strokeLinejoin="round"
          />
        </g>
      ))}
      {labels.map((label, i) => (
        <text key={t(label)} x={45 + i * 74} y="187" textAnchor="middle">
          {t(label)}
        </text>
      ))}
      {!hourly && (
        <>
          <text x="0" y="27">
            100%
          </text>
          <text x="9" y="163">
            50%
          </text>
        </>
      )}
    </svg>
  );
}
function App() {
  const { t } = useLanguage();
  const theme = useTheme();
  useApplyCallWaiting();
  useApplyAudioDevices();
  useChatReceiver();
  const unreadTexts = Object.values(useChat().unread).reduce((a, b) => a + b, 0);
  const { accounts } = useAccounts();
  // The real workspace is what ships. The built-in sample workspace is for working on the
  // design and can only be switched on in a development build.
  const [demo, setDemo] = useState(false);
  const sample = import.meta.env.DEV && demo;
  const you = accounts.find((a) => a.enabled) ?? accounts[0];
  const [page, setPage] = useState("Overview");
  const [search, setSearch] = useState("");
  const [direction, setDirection] = useState("Incoming");
  const [period, setPeriod] = useState("This week");
  const [selected, setSelected] = useState(groups.map((g) => g.name));
  const [notice, setNotice] = useState("");
  const [conferenceOpen, setConferenceOpen] = useState(false);
  const [meetingStart, setMeetingStart] = useState<MeetingStart>({});
  // A tapped meeting link: the app opens (or comes forward) and joins that room.
  useEffect(() => {
    if (!isTauri()) return;
    const open = (room: string) => {
      setMeetingStart({ join: room });
      setConferenceOpen(true);
    };
    const waiting = invoke<string | null>("take_pending_meeting")
      .then((room) => room && open(room))
      .catch(() => undefined);
    const stop = listen<string>("meeting-link", (event) => open(event.payload));
    return () => {
      void waiting;
      void stop.then((off) => off());
    };
  }, []);
  const [callingFeature, setCallingFeature] = useState<CallingFeature | null>(
    null,
  );
  const [routingPreview, setRoutingPreview] = useState(initialRoutingPreview);
  const [phoneTab, setPhoneTab] = useState<PhoneTab>("ring-groups");
  // null = closed; otherwise the number to start with ("" for an empty dialer).
  const [dialer, setDialer] = useState<string | null>(null);
  // Incoming call whose screen is minimized, and the tool to open when a
  // minimized call expands again.
  const [hiddenIncoming, setHiddenIncoming] = useState<string | null>(null);
  const [callTool, setCallTool] = useState<CallTool | undefined>();
  const [contactIndex, setContactIndex] = useState(0);
  const contact = people[contactIndex]!;
  const filtered = records.filter(
    (r) =>
      (direction === "Incoming" ? r.incoming : !r.incoming) &&
      `${r.person.name} ${r.number}`
        .toLowerCase()
        .includes(search.toLowerCase()),
  );
  return (
    <div className="app-shell">
      <header className="topbar">
        <a className="brand" href="#" onClick={() => setPage("Overview")}>
          <img className="brand-logo" src={logoUrl} alt="" aria-hidden="true" />
          YeyoFone
        </a>
        <label className="search">
          <Icon name="search" />
          <input
            aria-label={t("Search calls")}
            placeholder={t("Search calls")}
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
          {search && (
            <button
              aria-label={t("Clear search")}
              onClick={() => setSearch("")}
            >
              ×
            </button>
          )}
        </label>
        <LanguageSelector />
        <button
          className="theme-toggle icon-button"
          aria-label={t(
            theme.theme === "dark"
              ? "Switch to light mode"
              : "Switch to dark mode",
          )}
          title={t(
            theme.theme === "dark"
              ? "Switch to light mode"
              : "Switch to dark mode",
          )}
          onClick={() =>
            theme.choose(theme.theme === "dark" ? "light" : "dark")
          }
        >
          <Icon name={theme.theme === "dark" ? "sun" : "moon"} size={24} />
        </button>
        <button
          className="notification icon-button"
          aria-label={t("Show notifications")}
          onClick={() =>
            setNotice(
              "You’re viewing sample data. Live notifications will appear when your account is connected.",
            )
          }
        >
          <Icon name="bell" size={28} />
          <i />
        </button>
        <div className="profile">
          {sample ? (
            <Avatar person={people[0]!} online />
          ) : (
            <span className="avatar" style={{ background: "#d9e9ed" }}>
              {(you?.label ?? "?").slice(0, 2).toUpperCase()}
            </span>
          )}
          <div>
            <strong>
              {sample ? "Sarah Ndio" : (you?.label ?? t("No account"))}
            </strong>
            <small>
              {sample
                ? t("Team lead")
                : you
                  ? `${t("Extension")} ${you.username}`
                  : t("Add an account in Settings")}
            </small>
          </div>
        </div>
      </header>
      <aside className="sidebar" aria-label={t("Main navigation")}>
        <nav>
          {(
            [
              ["Overview", "grid"],
              ["Call history", "phone"],
              ["Voicemail", "voicemail"],
              ["Chat", "chat"],
              ["Statistics", "chart"],
              ["AI insights", "sparkles"],
              ["Transcribe", "mic"],
              ["Live calls", "headphones"],
              ["Phone system", "users"],
              ["Settings", "settings"],
              ["Contacts", "users"],
            ] as const
          ).map(([label, icon]) => (
            <button
              key={label}
              data-icon={icon}
              className={page === label ? "nav-item active" : "nav-item"}
              aria-label={t(label)}
              title={t(label)}
              aria-current={page === label ? "page" : undefined}
              onClick={() => {
                setPage(label);
                setPhoneTab("ring-groups");
                setNotice("");
              }}
            >
              <span className="sidebar-icon-disc">
                <Icon name={icon} size={25} />
              </span>
              {label === "Chat" && unreadTexts > 0 && (
                <span className="nav-unread">{unreadTexts}</span>
              )}
            </button>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <button
            className="nav-item nav-item--primary"
            data-icon="phone"
            aria-label={t("Open phone dialer")}
            title={t("Make a call")}
            onClick={() => setDialer("")}
          >
            <span className="sidebar-icon-disc">
              <Icon name="phone" size={24} />
            </span>
          </button>
          <button
            className="nav-item"
            data-icon="conference"
            aria-label={t("Video conference")}
            title={t("Video conference")}
            onClick={() => {
              setMeetingStart({});
              setConferenceOpen(true);
            }}
          >
            <span className="sidebar-icon-disc">
              <Icon name="conference" size={24} />
            </span>
          </button>
        </div>
      </aside>
      <main className="workspace">
        {/* Design-preview banner for working on the UI; not part of the built app. */}
        {import.meta.env.DEV && (
          <div className="preview-note">
            <span>
              <i /> {t("Design preview")}{" "}
              <span className="note-divider">/</span> {t("Sample data")}
            </span>
            <button
              type="button"
              className="preview-toggle"
              aria-pressed={demo}
              onClick={() => setDemo(!demo)}
            >
              {demo ? t("Sample workspace: on") : t("Sample workspace: off")}
            </button>
            <NativeStatus />
          </div>
        )}
        {notice && (
          <div className="notice" role="status">
            {t(notice)}
            <button
              aria-label={t("Dismiss notification")}
              onClick={() => setNotice("")}
            >
              ×
            </button>
          </div>
        )}
        {page === "Overview" && !sample ? (
          <PersonalOverview
            search={search}
            onDial={() => setDialer("")}
            onHistory={() => setPage("Call history")}
            onSettings={() => setPage("Settings")}
            onMeeting={(start) => {
              setMeetingStart(start);
              setConferenceOpen(true);
            }}
          />
        ) : page === "Statistics" && !sample ? (
          <PersonalStatistics
            onDial={() => setDialer("")}
            onSettings={() => setPage("Settings")}
          />
        ) : page === "Overview" ? (
          <Overview
            search={search}
            onNotice={setNotice}
            onContact={(index) => {
              setContactIndex(index);
              setPage("Contacts");
            }}
          />
        ) : page === "Call history" ? (
          <CallHistory search={search} />
        ) : page === "Voicemail" ? (
          <Voicemail />
        ) : page === "Live calls" ? (
          <LiveCalls onSettings={() => setPage("Settings")} />
        ) : page === "Phone system" ? (
          <PhoneSystem
            key={phoneTab}
            initialTab={phoneTab}
            onSettings={() => setPage("Settings")}
          />
        ) : page === "AI insights" ? (
          <AiInsights onSettings={() => setPage("Settings")} />
        ) : page === "Transcribe" ? (
          <Transcribe onSettings={() => setPage("Settings")} />
        ) : page === "Statistics" ? (
          <div className="dashboard-grid">
            <div className="left-column">
              <section>
                <div className="section-heading">
                  <h1>{t("Statistics")}</h1>
                  <div className="filters">
                    <select
                      aria-label={t("Statistics period")}
                      value={period}
                      onChange={(e) => setPeriod(e.target.value)}
                    >
                      <option value="This week">{t("This week")}</option>
                      <option value="Last week">{t("Last week")}</option>
                    </select>
                    <span>
                      {t(
                        period === "This week"
                          ? "04 July – 10 July"
                          : "27 June – 03 July",
                      )}
                    </span>
                  </div>
                </div>
                <div className="team-table">
                  <div className="team-row table-heading">
                    <span>{t("Team")}</span>
                    <span>{t("Calls")}</span>
                    <span>{t("Answered")}</span>
                    <span>{t("Answer rate")}</span>
                    <span />
                  </div>
                  {groups.map((group, i) => (
                    <button
                      className={`team-row ${selected.includes(group.name) ? "" : "muted"}`}
                      key={t(group.name)}
                      aria-pressed={selected.includes(group.name)}
                      onClick={() =>
                        setSelected((old) =>
                          old.includes(group.name)
                            ? old.filter((n) => n !== group.name)
                            : [...old, group.name],
                        )
                      }
                      title={t("Toggle team on chart")}
                    >
                      <span className="team-name">
                        <span className="row-number">{i + 1}</span>
                        <i style={{ background: group.color }} />
                        {t(group.name)}
                      </span>
                      <span>
                        {period === "This week"
                          ? group.calls
                          : Math.round(group.calls * 0.87)}
                      </span>
                      <span>
                        {period === "This week"
                          ? group.answered
                          : Math.round(group.answered * 0.87)}
                      </span>
                      <span>
                        {((group.answered / group.calls) * 100).toFixed(1)}%
                      </span>
                      <span className="ellipsis">···</span>
                    </button>
                  ))}
                </div>
                <div className="chart-card weekly">
                  <TrendChart visible={selected} />
                  {selected.length === 0 && (
                    <p className="chart-empty">
                      {t("Select a team above to show its trend.")}
                    </p>
                  )}
                </div>
              </section>
              <section className="call-statistics">
                <div className="section-heading">
                  <h2>{t("Call statistics")}</h2>
                  <span className="filter-label">{t("Priority accounts")}</span>
                </div>
                <div className="chart-card">
                  <TrendChart hourly />
                </div>
                <div className="metric-grid">
                  <div className="metric-card">
                    <div>
                      <small>
                        {t("Incoming")} <i className="metric-dot pale" />
                      </small>
                      <strong>154</strong>
                      <small>
                        {t("Answered")} <i className="metric-dot pink" />
                      </small>
                      <strong>92</strong>
                    </div>
                    <div className="donut">
                      <svg viewBox="0 0 120 120" aria-hidden="true">
                        <circle
                          cx="60"
                          cy="60"
                          r="51"
                          fill="none"
                          style={{ stroke: "var(--chart-grid)" }}
                          strokeWidth="3"
                        />
                        <circle
                          cx="60"
                          cy="60"
                          r="51"
                          fill="none"
                          stroke="#ee0864"
                          strokeWidth="3.5"
                          strokeDasharray="191 321"
                          strokeLinecap="round"
                          transform="rotate(-90 60 60)"
                        />
                      </svg>
                      <span>
                        59.7<small>%</small>
                      </span>
                    </div>
                  </div>
                  <div
                    className="bar-card"
                    aria-label="Sample daily call volume"
                  >
                    <div className="bars">
                      {[42, 65, 50, 38, 29, 76, 63, 34, 45, 58].map(
                        (height, i) => (
                          <div key={i}>
                            <span style={{ height: `${height + 17}%` }} />
                            <i style={{ height: `${height}%` }} />
                          </div>
                        ),
                      )}
                    </div>
                    <span className="bar-caption">
                      {t("01 July – 10 July")}
                    </span>
                  </div>
                </div>
              </section>
            </div>
            <div className="right-column">
              <section>
                <div className="section-heading recordings-heading">
                  <h2>{t("Call recordings")}</h2>
                  <div className="tabs" aria-label={t("Call direction")}>
                    {["Incoming", "Outgoing"].map((tab) => (
                      <button
                        key={t(tab)}
                        aria-pressed={direction === tab}
                        className={direction === tab ? "selected" : ""}
                        onClick={() => setDirection(tab)}
                      >
                        {t(tab)}
                      </button>
                    ))}
                  </div>
                  <span className="filter-label">{t("10 July")}</span>
                </div>
                <div className="recording-table">
                  <div className="record-row table-heading">
                    <span>{t("Operator")}</span>
                    <span>{t("Time")}</span>
                    <span>{t("Customer number")}</span>
                    <span>{t("Duration")}</span>
                    <span />
                  </div>
                  {filtered.map((record) => (
                    <div className="record-row" key={record.id}>
                      <div className="operator-name">
                        <Avatar person={record.person} />
                        <div>
                          <strong>{record.person.name}</strong>
                          <small>{t(record.person.role)}</small>
                        </div>
                      </div>
                      <span>{record.time}</span>
                      <span>{record.number}</span>
                      <span>00:{record.duration}</span>
                      <div className="record-actions">
                        <button
                          className="icon-button"
                          aria-label={`Preview recording from ${record.person.name}`}
                          onClick={() =>
                            setNotice(
                              "This is a design preview. No audio is attached to sample recordings.",
                            )
                          }
                        >
                          <Icon name="play" size={18} />
                        </button>
                        <button
                          className="icon-button"
                          aria-label={`Download recording from ${record.person.name}`}
                          onClick={() =>
                            setNotice(
                              "There is no downloadable audio for this sample recording.",
                            )
                          }
                        >
                          <Icon name="download" size={18} />
                        </button>
                      </div>
                    </div>
                  ))}
                  {filtered.length === 0 && (
                    <p className="empty-state">
                      {t("No sample calls match your search.")}
                    </p>
                  )}
                </div>
                <p className="record-count">
                  {t(`${filtered.length} sample recordings`)}
                </p>
              </section>
              <section className="operators-section">
                <div className="section-heading">
                  <h2>{t("Operator status")}</h2>
                  <span className="subtle">{t("3 available · 1 offline")}</span>
                </div>
                <OperatorCards search={search} />
              </section>
            </div>
          </div>
        ) : page === "Chat" ? (
          <ChatPage search={search} />
        ) : page === "Contacts" && !sample ? (
          <ContactsPage
            search={search}
            onCall={(number) => setDialer(number)}
          />
        ) : page === "Operators" && !sample ? (
          <OperatorsUnavailable />
        ) : page === "Contacts" ? (
          <div className="contact-page">
            <p className="ws-sample-note" role="note">
              {t(
                "Sample contacts. A real directory needs a phone system connection.",
              )}
            </p>
            <div className="contact-breadcrumb">
              <span>{t("Contacts")}</span>
              <span>›</span>
              <select
                aria-label={t("Select contact")}
                value={contactIndex}
                onChange={(e) => setContactIndex(Number(e.target.value))}
              >
                {people.map((person, i) => (
                  <option key={person.name} value={i}>
                    {person.name}
                  </option>
                ))}
              </select>
            </div>
            <div className="contact-grid">
              <div className="contact-left">
                <section className="contact-profile">
                  <div className="contact-portrait">
                    <Avatar person={contact} />
                  </div>
                  <div className="contact-information">
                    <h1>{contact.name}</h1>
                    <p>
                      {t(
                        contact.role === "Team lead"
                          ? "Senior Manager"
                          : contact.role,
                      )}
                    </p>
                    <div className="contact-line">
                      <Icon name="phone" />
                      <span>
                        +44 7700 900010{" "}
                        <span className="extension">
                          ext. {1005 + contactIndex}
                        </span>
                      </span>
                    </div>
                    <div className="contact-line">
                      <Icon name="smartphone" />
                      <span>+44 7700 9000{20 + contactIndex}</span>
                    </div>
                    <div className="contact-line contact-email">
                      <Icon name="mail" />
                      <span>
                        {contact.name.toLowerCase().replace(" ", ".")}
                        @example.com
                      </span>
                    </div>
                  </div>
                </section>
                <section className="participation-section">
                  <h2>{t("Group participation")}</h2>
                  <div className="participation-row table-heading">
                    <span>{t("Title")}</span>
                    <span>{t("Members")}</span>
                    <span>{t("Position in a group")}</span>
                  </div>
                  {[
                    ["West Callcenter", "24", "Head of group"],
                    ["Team leaders", "12", "Member"],
                    ["Sales Department", "35", "Head of group"],
                  ].map((row) => (
                    <div className="participation-row" key={row[0]}>
                      {row.map((value, i) => (
                        <span key={i}>{t(value)}</span>
                      ))}
                    </div>
                  ))}
                </section>
                <section className="participation-section">
                  <h2>{t("Route participation")}</h2>
                  <div className="participation-row table-heading">
                    <span>{t("Route")}</span>
                    <span>{t("Element")}</span>
                    <span>{t("Queue")}</span>
                  </div>
                  {[
                    ["Sales enquiries", "Transfer to user", "—"],
                    ["Sales enquiries", "Queue", "West Callcenter"],
                    ["Website enquiries", "Queue", "West Callcenter"],
                  ].map((row, index) => (
                    <div className="participation-row" key={index}>
                      {row.map((value, i) => (
                        <span key={i}>{t(value)}</span>
                      ))}
                    </div>
                  ))}
                </section>
              </div>
              <section className="contact-recordings">
                <div className="section-heading recordings-heading">
                  <h2>{t("Call recordings")}</h2>
                  <div
                    className="tabs"
                    aria-label={t("Contact call direction")}
                  >
                    {["Incoming", "Outgoing"].map((tab) => (
                      <button
                        key={t(tab)}
                        aria-pressed={direction === tab}
                        className={direction === tab ? "selected" : ""}
                        onClick={() => setDirection(tab)}
                      >
                        {t(tab)}
                      </button>
                    ))}
                  </div>
                  <span className="filter-label">{t("10 July")}</span>
                </div>
                <div className="contact-record-table">
                  <div className="contact-record-row table-heading">
                    <span>{t("Time")}</span>
                    <span>{t("Client number")}</span>
                    <span>{t("Duration")}</span>
                    <span />
                  </div>
                  {records
                    .filter(
                      (r) =>
                        (direction === "Incoming" ? r.incoming : !r.incoming) &&
                        (!search ||
                          `${contact.name} ${r.number}`
                            .toLowerCase()
                            .includes(search.toLowerCase())),
                    )
                    .map((record) => (
                      <div className="contact-record-row" key={record.id}>
                        <span>{record.time}</span>
                        <span>{record.number}</span>
                        <span>00:{record.duration}</span>
                        <div className="record-actions">
                          <button
                            className="icon-button"
                            aria-label={`Play sample call at ${record.time}`}
                            onClick={() =>
                              setNotice(
                                "This is a design preview. No audio is attached to sample recordings.",
                              )
                            }
                          >
                            <Icon name="play" size={19} />
                          </button>
                          <button
                            className="icon-button"
                            aria-label={`Download sample call at ${record.time}`}
                            onClick={() =>
                              setNotice(
                                "There is no downloadable audio for this sample recording.",
                              )
                            }
                          >
                            <Icon name="download" size={20} />
                          </button>
                        </div>
                      </div>
                    ))}
                </div>
                <p className="record-count">
                  {t(`Sample recordings · ${contact.name}`)}
                </p>
              </section>
            </div>
          </div>
        ) : page === "Operators" ? (
          <section className="standalone">
            <div className="section-heading">
              <h1>{t("Operators")}</h1>
              <span className="subtle">{t("Sample team")}</span>
            </div>
            <OperatorCards search={search} />
          </section>
        ) : (
          <section className="standalone settings-panel">
            <h1>{t("Settings")}</h1>
            <Accounts />
            <h2>{t("Diagnostics")}</h2>
            <DiagnosticsSettings />
            <h2>{t("AI assistant")}</h2>
            <AiSettings />
            <PbxSettings />
            <h2>{t("Calls")}</h2>
            <AudioDeviceSettings />
            <SetupTest />
            <CallWaitingSettings />
            <LaunchAtLogin />
            <h2>{t("Call recording storage")}</h2>
            {/* Call history reloads its list whenever it opens, so there's nothing to refresh here. */}
            <RecordingCloudSettings onChange={() => {}} />
            <h2>{t("Calling features")}</h2>
            <p>{t("Preview settings · Not saved to your phone system yet")}</p>
            <div className="settings-features">
              <button
                onClick={() => {
                  setPhoneTab("forwarding");
                  setPage("Phone system");
                }}
              >
                <span className="settings-features__icon">
                  <Icon name="arrow" size={20} />
                </span>
                <span>
                  <strong>{t("Call forwarding")}</strong>
                  <small>
                    {t(
                      "Set on your PBX: busy, unanswered and unreachable rules",
                    )}
                  </small>
                </span>
              </button>
              {(
                [
                  [
                    "ring-groups",
                    "Ring groups",
                    "Ring several extensions at once",
                    "users",
                  ],
                  [
                    "audio-conference",
                    "Audio conference",
                    "A voice-only room for a group call",
                    "phone",
                  ],
                ] as const
              ).map(([kind, label, description, icon]) => (
                <button key={kind} onClick={() => setCallingFeature(kind)}>
                  <span className="settings-features__icon">
                    <Icon name={icon} size={20} />
                  </span>
                  <span>
                    <strong>{t(label)}</strong>
                    <small>{t(description)}</small>
                  </span>
                </button>
              ))}
            </div>
            <h2>{t("Appearance")}</h2>
            <div
              className="theme-choice"
              role="radiogroup"
              aria-label={t("Theme")}
            >
              {(
                [
                  ["light", "Light", "sun"],
                  ["dark", "Dark", "moon"],
                  ["system", "System", "monitor"],
                ] as const
              ).map(([value, label, icon]) => (
                <button
                  key={value}
                  role="radio"
                  aria-checked={theme.choice === value}
                  className={theme.choice === value ? "selected" : ""}
                  onClick={() => theme.choose(value)}
                >
                  <Icon name={icon} size={20} />
                  {t(label)}
                </button>
              ))}
            </div>
            <p>
              {t(
                theme.choice === "system"
                  ? "Follows your computer’s light or dark setting."
                  : "Stays the same whatever your computer uses.",
              )}
            </p>
          </section>
        )}
        {import.meta.env.DEV && (
          <footer>
            YeyoFone Desktop{" "}
            <span>{t("Sample workspace · No live calls connected")}</span>
          </footer>
        )}
      </main>
      {callingFeature && (
        <CallingFeatures
          key={callingFeature}
          kind={callingFeature}
          settings={routingPreview}
          onSave={setRoutingPreview}
          onClose={() => setCallingFeature(null)}
          onCall={(destination) => {
            setCallingFeature(null);
            setDialer(destination);
          }}
        />
      )}
      {conferenceOpen && (
        <Meetings
          start={meetingStart}
          onClose={() => setConferenceOpen(false)}
          myName={sample ? "Sarah Ndio" : (you?.label ?? "")}
        />
      )}
      <CallBar
        hidden={(calls) =>
          dialer !== null ||
          calls.some(
            (c) => c.direction === "incoming" && hiddenIncoming !== c.id,
          )
        }
        onExpand={(calls, tool) => {
          setCallTool(tool);
          // An answered incoming call reopens in its own screen; others in the dialer.
          if (calls.some((c) => c.direction === "incoming"))
            setHiddenIncoming(null);
          else setDialer("");
        }}
      />
      <HandoffBanner onTakenOver={() => setDialer("")} />
      <AutoRecorder />
      <ConferenceHost />
      <QuitGuard />
      <IncomingCall
        key={callTool ?? "screen"}
        hiddenId={hiddenIncoming}
        onHide={(id) => {
          setHiddenIncoming(id);
          setCallTool(undefined);
        }}
        initialTool={callTool}
      />
      {dialer !== null && (
        <Dialer
          initialDestination={dialer}
          initialTool={callTool}
          onClose={() => {
            setDialer(null);
            setCallTool(undefined);
          }}
        />
      )}
    </div>
  );
}
function Overview({
  search,
  onNotice,
  onContact,
}: {
  search: string;
  onNotice: (message: string) => void;
  onContact: (index: number) => void;
}) {
  const { t } = useLanguage();
  const [direction, setDirection] = useState("Incoming");
  const [routeDirection, setRouteDirection] = useState("Incoming");
  const [route, setRoute] = useState("Site sale");
  const [paused, setPaused] = useState<string[]>([]);
  const routes = [
    { name: "Site sale", total: 124, answered: "71.7%" },
    { name: "Newspaper sale", total: 76, answered: "64.5%" },
    { name: "Internet sale", total: 212, answered: "80.1%" },
  ];
  const queues = [
    {
      name: "East call center",
      operators: 3,
      waiting: 12,
      route: "Site sale",
      color: "#ee0864",
    },
    {
      name: "West call center",
      operators: 2,
      waiting: 4,
      route: "Newspaper sale",
      color: "#f4c441",
    },
    {
      name: "South call center",
      operators: 2,
      waiting: 4,
      route: "Internet sale",
      color: "#b6db83",
    },
  ];
  const calls = records.filter(
    (r) =>
      (direction === "Incoming" ? r.incoming : !r.incoming) &&
      `${r.person.name} ${r.number}`
        .toLowerCase()
        .includes(search.toLowerCase()),
  );
  return (
    <div className="overview-grid">
      <div className="overview-left">
        <section>
          <div className="section-heading">
            <h1>{t("Call statistics")}</h1>
            <div className="filters">
              <select
                aria-label={t("Statistics route")}
                value={route}
                onChange={(e) => setRoute(e.target.value)}
              >
                {routes.map((r) => (
                  <option key={t(r.name)} value={t(r.name)}>
                    {t(r.name)}
                  </option>
                ))}
              </select>
              <span className="filter-label">{t("10 July")}</span>
            </div>
          </div>
          <div className="chart-card overview-chart">
            <TrendChart hourly />
          </div>
          <div className="metric-grid">
            <div className="metric-card">
              <div>
                <small>
                  {t("Total")} <i className="metric-dot pale" />
                </small>
                <strong>
                  {route === "Site sale"
                    ? 154
                    : route === "Newspaper sale"
                      ? 98
                      : 246}
                </strong>
                <small>
                  {t("Answered")} <i className="metric-dot blue" />
                </small>
                <strong>
                  {route === "Site sale"
                    ? 92
                    : route === "Newspaper sale"
                      ? 59
                      : 147}
                </strong>
              </div>
              <div className="donut">
                <svg viewBox="0 0 120 120" aria-hidden="true">
                  <circle
                    cx="60"
                    cy="60"
                    r="51"
                    fill="none"
                    style={{ stroke: "var(--chart-grid)" }}
                    strokeWidth="3"
                  />
                  <circle
                    cx="60"
                    cy="60"
                    r="51"
                    fill="none"
                    stroke="#58b2ed"
                    strokeWidth="3.5"
                    strokeDasharray="191 321"
                    strokeLinecap="round"
                    transform="rotate(-90 60 60)"
                  />
                </svg>
                <span>
                  59.7<small>%</small>
                </span>
              </div>
            </div>
            <div className="bar-card">
              <div className="bars">
                {[42, 65, 50, 38, 29, 76, 63, 34, 45, 58].map((height, i) => (
                  <div key={i}>
                    <span style={{ height: `${height + 17}%` }} />
                    <i style={{ height: `${height}%` }} />
                  </div>
                ))}
              </div>
              <span className="bar-caption">{t("01 July – 10 July")}</span>
            </div>
          </div>
        </section>
        <section className="overview-recordings">
          <div className="section-heading recordings-heading">
            <h2>{t("Call recordings")}</h2>
            <div className="tabs" aria-label={t("Overview call direction")}>
              {["Incoming", "Outgoing"].map((tab) => (
                <button
                  key={t(tab)}
                  aria-pressed={direction === tab}
                  className={direction === tab ? "selected" : ""}
                  onClick={() => setDirection(tab)}
                >
                  {t(tab)}
                </button>
              ))}
            </div>
            <span className="filter-label">{t("10 July")}</span>
          </div>
          <div className="overview-record-row table-heading">
            <span>{t("Time")}</span>
            <span>{t("Operator")}</span>
            <span>{t("Client number")}</span>
            <span>{t("Duration")}</span>
            <span />
          </div>
          {calls.map((record) => (
            <div className="overview-record-row" key={record.id}>
              <span>{record.time}</span>
              <div className="operator-name">
                <Avatar person={record.person} />
                <div>
                  <strong>{record.person.name}</strong>
                  <small>{t(record.person.role)}</small>
                </div>
              </div>
              <span>{record.number}</span>
              <span>00:{record.duration}</span>
              <div className="record-actions">
                <button
                  className="icon-button"
                  aria-label={`Play sample recording at ${record.time}`}
                  onClick={() =>
                    onNotice("No audio is attached to this sample recording.")
                  }
                >
                  <Icon name="play" size={18} />
                </button>
                <button
                  className="icon-button"
                  aria-label={`Download sample recording at ${record.time}`}
                  onClick={() =>
                    onNotice(
                      "Sample recordings do not contain downloadable audio.",
                    )
                  }
                >
                  <Icon name="download" size={18} />
                </button>
              </div>
            </div>
          ))}
          {calls.length === 0 && (
            <p className="empty-state">
              {t("No sample recordings match your search.")}
            </p>
          )}
        </section>
      </div>
      <div className="overview-right">
        <section>
          <div className="section-heading">
            <h2>{t("Routes")}</h2>
            <div className="tabs" aria-label={t("Route direction")}>
              {["Incoming", "Outgoing"].map((tab) => (
                <button
                  key={t(tab)}
                  className={routeDirection === tab ? "selected" : ""}
                  aria-pressed={routeDirection === tab}
                  onClick={() => setRouteDirection(tab)}
                >
                  {t(tab)}
                </button>
              ))}
            </div>
          </div>
          <div className="route-row table-heading">
            <span>{t("Name")}</span>
            <span>{t("Total")}</span>
            <span>{t("Answered")}</span>
            <span />
            <span />
          </div>
          {routes
            .filter((r) => r.name.toLowerCase().includes(search.toLowerCase()))
            .map((r) => (
              <div className="route-row" key={t(r.name)}>
                <strong>{t(r.name)}</strong>
                <span>
                  {routeDirection === "Incoming"
                    ? r.total
                    : Math.round(r.total * 0.6)}
                </span>
                <span>{r.answered}</span>
                <button
                  className={`pause-button ${paused.includes(r.name) ? "paused" : ""}`}
                  aria-pressed={paused.includes(r.name)}
                  onClick={() => {
                    setPaused((old) =>
                      old.includes(r.name)
                        ? old.filter((n) => n !== r.name)
                        : [...old, r.name],
                    );
                    onNotice(
                      "Route status changed in this design preview only. Live routing is not connected.",
                    );
                  }}
                >
                  <Icon
                    name={paused.includes(r.name) ? "play" : "pause"}
                    size={14}
                  />
                  {t(paused.includes(r.name) ? "Resume" : "Pause")}
                </button>
                <button
                  className="ellipsis"
                  aria-label={`Details for ${t(r.name)}`}
                  onClick={() =>
                    onNotice(
                      `${t(r.name)}: sample route. No live routing configuration is connected.`,
                    )
                  }
                >
                  ···
                </button>
              </div>
            ))}
        </section>
        <section className="overview-queues">
          <div className="section-heading">
            <h2>{t("Queues")}</h2>
          </div>
          <div className="queue-row table-heading">
            <span>{t("Name")}</span>
            <span>{t("Operators")}</span>
            <span>{t("In queue")}</span>
            <span>{t("Route")}</span>
            <span />
          </div>
          {queues
            .filter((q) =>
              `${t(q.name)} ${t(q.route)}`
                .toLowerCase()
                .includes(search.toLowerCase()),
            )
            .map((q) => (
              <div className="queue-row" key={t(q.name)}>
                <strong>{t(q.name)}</strong>
                <span>{q.operators}</span>
                <span className="queue-count">
                  <i style={{ borderColor: q.color }} />
                  {q.waiting}
                </span>
                <strong>{t(q.route)}</strong>
                <button
                  className="ellipsis"
                  aria-label={`Details for ${t(q.name)}`}
                  onClick={() =>
                    onNotice(
                      `${t(q.name)}: ${q.operators} sample operators, ${q.waiting} sample waiting calls. No live queue is connected.`,
                    )
                  }
                >
                  ···
                </button>
              </div>
            ))}
        </section>
        <section className="overview-contacts">
          <div className="section-heading">
            <h2>{t("Contacts")}</h2>
          </div>
          <div className="overview-contact-grid">
            {people
              .filter((p) =>
                p.name.toLowerCase().includes(search.toLowerCase()),
              )
              .map((person) => {
                const i = people.indexOf(person);
                return (
                  <button
                    className="overview-contact-card"
                    key={person.name}
                    onClick={() => onContact(i)}
                    aria-label={t(`Open contact ${person.name}`)}
                  >
                    <div className="operator-name">
                      <Avatar person={person} online />
                      <div>
                        <strong>{person.name}</strong>
                        <small>{t(person.role)}</small>
                      </div>
                    </div>
                    <div className="contact-card-number">
                      <span>{1005 + i}</span>
                      <span>+44 7700 9000{10 + i}</span>
                    </div>
                    <span className="contact-card-email">
                      {person.name.toLowerCase().replace(" ", ".")}@example.com
                    </span>
                  </button>
                );
              })}
          </div>
        </section>
      </div>
    </div>
  );
}

function OperatorCards({ search }: { search: string }) {
  const { t } = useLanguage();
  const visible = people.filter((p) =>
    p.name.toLowerCase().includes(search.toLowerCase()),
  );
  return (
    <div className="operator-grid">
      {visible.map((person) => {
        const i = people.indexOf(person);
        return (
          <article className="operator-card" key={person.name}>
            <div className="operator-name">
              <Avatar person={person} online={i !== 3} />
              <div>
                <strong>{person.name}</strong>
                <small>{t(person.role)}</small>
              </div>
            </div>
            {i !== 3 ? (
              <>
                <span className="operator-time">
                  {["03:32", "01:26", "02:14"][i]}
                </span>
                <div className="operator-detail">
                  <Icon name="arrow" size={14} />
                  <span>+44 7700 9000{i + 10}</span>
                </div>
              </>
            ) : (
              <p className="offline">{t("Unavailable")}</p>
            )}
          </article>
        );
      })}
      {visible.length === 0 && (
        <p className="empty-state">{t("No operators match your search.")}</p>
      )}
    </div>
  );
}
const root = document.getElementById("root");
if (!root) throw new Error("Missing application root");
createRoot(root).render(
  <LanguageProvider>
    <App />
  </LanguageProvider>,
);
