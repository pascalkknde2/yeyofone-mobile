import { test, expect } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import { QuitPrompt } from "../src/QuitGuard";
import { LanguageProvider } from "../src/i18n";
import { translations } from "../src/translations";

const render = (open: boolean) =>
  renderToStaticMarkup(
    <LanguageProvider>
      <QuitPrompt open={open} onStay={() => {}} onQuit={() => {}} />
    </LanguageProvider>,
  );

test("the quit question offers to keep the call or to quit and end it", () => {
  const html = render(true);
  expect(html).toContain("Quit while on a call?");
  expect(html).toContain("Keep the call");
  expect(html).toContain("Quit and end the call");
});

test("keeping the call is the default (first and focused) choice", () => {
  const html = render(true);
  expect(html.indexOf("Keep the call")).toBeLessThan(
    html.indexOf("Quit and end the call"),
  );
  expect(html).toContain("autofocus");
});

test("every wording of the question is translated into French, Spanish and German", () => {
  for (const text of [
    "Quit while on a call?",
    "Quitting ends your call. Stay to keep talking.",
    "Keep the call",
    "Quit and end the call",
  ]) {
    expect(translations[text]?.fr).toBeTruthy();
    expect(translations[text]?.es).toBeTruthy();
    expect(translations[text]?.de).toBeTruthy();
  }
});
