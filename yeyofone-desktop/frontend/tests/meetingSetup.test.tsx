import { expect, test } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import { MeetingSetup } from "../src/MeetingSetup";
import { LanguageProvider } from "../src/i18n";
import { translations } from "../src/translations";

const render = (props: Partial<Parameters<typeof MeetingSetup>[0]> = {}) =>
  renderToStaticMarkup(
    <LanguageProvider>
      <MeetingSetup
        myName="Pat"
        error=""
        joining={false}
        onJoin={() => {}}
        onClose={() => {}}
        onFullscreen={() => {}}
        {...props}
      />
    </LanguageProvider>,
  );

test("the window offers the camera, a link, a time and the three actions", () => {
  const html = render();
  for (const text of [
    "Set up your meeting room",
    "Copy invitation link",
    "yeyofone://meeting/meeting-",
    "Now",
    "Later",
    "Invite your colleagues",
    "Invite by email",
    "Discard",
    "Send invites",
    "Start a meeting",
  ])
    expect(html).toContain(text);
  expect(html).toContain("Invited (0)");
});

test("inviting needs someone to invite, and a problem is shown", () => {
  const html = render({ error: "Couldn't join the meeting." });
  expect(html).toMatch(/<button[^>]*disabled=""[^>]*>Send invites<\/button>/);
  expect(html).toContain("Couldn&#x27;t join the meeting.");
  expect(html).toContain("Nobody invited yet.");
});

test("every sentence of the window is translated", () => {
  const html = render();
  for (const text of [
    "Set up your meeting room",
    "Copy invitation link",
    "Invite your colleagues",
    "Invite by email",
    "Send invites",
    "Start a meeting",
    "Nobody invited yet.",
    "Pick a time that has not passed.",
    "Couldn't save the meeting. Your phone system's add-on may need to be updated.",
  ]) {
    const entry = (translations as Record<string, Record<string, string>>)[
      text
    ];
    expect(entry, text).toBeDefined();
    expect(entry.fr && entry.es && entry.de).toBeTruthy();
  }
  expect(html.length).toBeGreaterThan(1000);
});
