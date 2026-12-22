import { expect, test } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import { MeetingsCardView } from "../src/MeetingsCard";
import { LanguageProvider } from "../src/i18n";
import { translations } from "../src/translations";
import type { ScheduledMeeting } from "../src/meeting";

const meeting = (
  n: number,
  extra: Partial<ScheduledMeeting> = {},
): ScheduledMeeting => ({
  id: String(n).padStart(16, "0"),
  title: `Sync ${n}`,
  room: `sync-${n}`,
  start: 1_900_000_000 + n * 3600,
  created: 0,
  invited: [],
  guests: [],
  host: "Pat",
  hostExtension: "1002",
  mine: false,
  ...extra,
});

const render = (props: Partial<Parameters<typeof MeetingsCardView>[0]> = {}) =>
  renderToStaticMarkup(
    <LanguageProvider>
      <MeetingsCardView
        list={[]}
        failed={false}
        loading={false}
        copied={null}
        onOpen={() => {}}
        onCopy={() => {}}
        {...props}
      />
    </LanguageProvider>,
  );

test("the card always offers to start or schedule a meeting", () => {
  for (const html of [
    render(),
    render({ failed: true }),
    render({ loading: true }),
  ]) {
    expect(html).toContain("Start a meeting");
    expect(html).toContain("Schedule");
  }
  expect(render()).toContain("No meetings coming up.");
});

test("a phone system that cannot list meetings is explained", () => {
  expect(render({ failed: true })).toContain("latest phone system add-on");
});

test("it lists the first three meetings and counts the rest", () => {
  const html = render({ list: [1, 2, 3, 4, 5].map((n) => meeting(n)) });
  expect(html).toContain("Sync 1");
  expect(html).toContain("Sync 3");
  expect(html).not.toContain("Sync 4");
  expect(html).toContain("See all meetings");
  expect(html).toContain("(5)");
});

test("a meeting says who hosts it and when, or that it is happening now", () => {
  const html = render({
    list: [meeting(1, { mine: true }), meeting(2, { start: 0, created: 5 })],
  });
  expect(html).toContain("You host");
  expect(html).toContain("Happening now");
  expect(html).toContain("Pat");
  expect(render({ list: [meeting(1)], copied: "sync-1" })).toContain("Copied");
});

test("the card's sentences are translated", () => {
  for (const text of [
    "Meetings",
    "Start a video meeting, or plan one and invite your colleagues.",
    "Schedule",
    "Upcoming meetings need the latest phone system add-on.",
    "Copied",
    "See all meetings",
  ]) {
    const entry = (translations as Record<string, Record<string, string>>)[
      text
    ];
    expect(entry, text).toBeDefined();
    expect(entry.fr && entry.es && entry.de).toBeTruthy();
  }
});
