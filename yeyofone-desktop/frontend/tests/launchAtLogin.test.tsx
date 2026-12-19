import { test, expect } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import { LaunchAtLoginView } from "../src/LaunchAtLogin";
import { LanguageProvider } from "../src/i18n";
import { translations } from "../src/translations";

const render = (enabled: boolean, failed = false) =>
  renderToStaticMarkup(
    <LanguageProvider>
      <LaunchAtLoginView
        enabled={enabled}
        failed={failed}
        onChange={() => {}}
      />
    </LanguageProvider>,
  );

test("the choice shows what the computer reports and says what it does", () => {
  expect(render(false)).not.toContain("checked");
  expect(render(true)).toContain("checked");
  expect(render(false)).toContain("Open YeyoFone when I sign in");
  expect(render(false)).toContain("Off by default");
});

test("a refused change is shown to the user", () => {
  expect(render(false, true)).toContain('role="alert"');
  expect(render(false, false)).not.toContain('role="alert"');
});

test("the wording is translated into French, Spanish and German", () => {
  for (const text of [
    "Open YeyoFone when I sign in",
    "YeyoFone starts in the tray without a window, so your phone is ready to ring. Off by default.",
    "The computer did not accept the change. Try again.",
  ]) {
    for (const lang of ["fr", "es", "de"] as const) {
      expect(translations[text]?.[lang]).toBeTruthy();
    }
  }
});
