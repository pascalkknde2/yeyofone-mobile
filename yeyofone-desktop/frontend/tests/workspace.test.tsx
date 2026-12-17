import { test, expect, mock } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import type { HistoryEntry } from "../src/recentCalls";

const day = new Date();
const row = (id: string, extra: Partial<HistoryEntry> = {}): HistoryEntry => ({
  id,
  accountId: "a1",
  direction: "incoming",
  remoteParty: "1001",
  state: "ended",
  reason: "remote_hangup",
  sipCode: null,
  startedAtMs: new Date(
    day.getFullYear(),
    day.getMonth(),
    day.getDate(),
    1,
  ).getTime(),
  endedAtMs: null,
  durationSeconds: 90,
  recordingId: "r",
  recordingAvailable: false,
  recordingCloud: false,
  recordingDeleted: false,
  recordingPendingDelete: false,
  ...extra,
});

let history: HistoryEntry[] = [];
let accounts: {
  id: string;
  label: string;
  username: string;
  enabled: boolean;
}[] = [];
mock.module("../src/useCallHistory", () => ({
  useCallHistory: () => ({ rows: history, loading: false, error: false }),
}));
mock.module("../src/useAccounts", () => ({
  useAccounts: () => ({ accounts }),
}));

const { LanguageProvider } = await import("../src/i18n");
const { PersonalOverview, PersonalStatistics } =
  await import("../src/Workspace");
const noop = () => {};
const page = (node: React.ReactNode) =>
  renderToStaticMarkup(<LanguageProvider>{node}</LanguageProvider>);
const text = (html: string) =>
  html.replace(/<[^>]+>/g, " ").replace(/\s+/g, " ");

test("a new profile with no account asks for one, with no sample numbers", () => {
  history = [];
  accounts = [];
  const html = text(
    page(
      <PersonalOverview
        search=""
        onDial={noop}
        onHistory={noop}
        onSettings={noop}
      />,
    ),
  );
  expect(html).toContain("No calls yet");
  expect(html).toContain("Add your phone account in Settings");
  expect(html).toContain("Open Settings");
  expect(html).not.toMatch(/Sarah|Alex Morgan|Site sale|154/);
});

test("a new profile with an account offers the first call", () => {
  history = [];
  accounts = [{ id: "a1", label: "Desk", username: "1006", enabled: true }];
  const html = text(
    page(<PersonalStatistics onDial={noop} onSettings={noop} />),
  );
  expect(html).toContain("No calls yet");
  expect(html).toContain("Make a call");
});

test("the overview shows the real totals and recent calls", () => {
  accounts = [{ id: "a1", label: "Desk", username: "1006", enabled: true }];
  history = [
    row("a"),
    row("b", {
      reason: "missed_call",
      durationSeconds: 0,
      remoteParty: "1002",
    }),
    row("c", {
      direction: "outgoing",
      remoteParty: "1003",
      durationSeconds: 30,
    }),
    row("live", { state: "connected", reason: null, remoteParty: "1004" }),
  ];
  const html = text(
    page(
      <PersonalOverview
        search=""
        onDial={noop}
        onHistory={noop}
        onSettings={noop}
      />,
    ),
  );
  // Three finished calls; the one still in progress is listed but not counted.
  expect(html).toMatch(/Calls 3/);
  expect(html).toMatch(/Answered 2/);
  expect(html).toMatch(/Missed 1/);
  expect(html).toContain("Talk time 2 min");
  expect(html).toContain("1004");
  expect(html).toContain("In progress");
  expect(html).toContain("Missed");
});

test("search filters the recent calls by number", () => {
  history = [row("a"), row("b", { remoteParty: "2002" })];
  const html = text(
    page(
      <PersonalOverview
        search="2002"
        onDial={noop}
        onHistory={noop}
        onSettings={noop}
      />,
    ),
  );
  expect(html).toContain("2002");
  expect(html).not.toContain("1001");
  const none = text(
    page(
      <PersonalOverview
        search="9999"
        onDial={noop}
        onHistory={noop}
        onSettings={noop}
      />,
    ),
  );
  expect(none).toContain("No calls match your search.");
});

test("statistics split the calls by direction and account", () => {
  accounts = [{ id: "a1", label: "Desk", username: "1006", enabled: true }];
  history = [
    row("a"),
    row("b", { direction: "outgoing" }),
    row("c", { reason: "missed_call", durationSeconds: 0 }),
  ];
  const html = text(
    page(<PersonalStatistics onDial={noop} onSettings={noop} />),
  );
  expect(html).toMatch(/Incoming 2/);
  expect(html).toMatch(/Outgoing 1/);
  expect(html).toContain("50.0%");
  expect(html).toContain("Desk (1006)");
  expect(html).toContain("Team totals appear here");
});
