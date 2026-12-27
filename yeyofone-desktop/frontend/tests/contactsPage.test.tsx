import { test, expect } from "bun:test";
import { renderToStaticMarkup } from "react-dom/server";
import { ContactsView, OperatorsUnavailable } from "../src/Contacts";
import { LanguageProvider } from "../src/i18n";
import { translations } from "../src/translations";
import type { Contact } from "../src/contactStore";

const ada: Contact = {
  id: "a",
  name: "Ada Lovelace",
  number: "+44 20 7946 0000",
  email: "",
  note: "",
};
const render = (contacts: Contact[], search = "", saveFailed = false) =>
  renderToStaticMarkup(
    <LanguageProvider>
      <ContactsView
        contacts={contacts}
        search={search}
        saveFailed={saveFailed}
        onSave={() => {}}
        onRemove={() => {}}
        onCall={() => {}}
        onFavorite={() => {}}
      />
    </LanguageProvider>,
  );

test("a new profile shows an empty state and no sample people", () => {
  const html = render([]);
  expect(html).toContain("No contacts yet");
  for (const sample of [
    "Sarah Ndio",
    "Alex Morgan",
    "Maya Wilson",
    "Daniel Evans",
  ])
    expect(html).not.toContain(sample);
});

test("a saved contact is listed with call, edit and delete", () => {
  const html = render([ada]);
  expect(html).toContain("Ada Lovelace");
  expect(html).toContain("+44 20 7946 0000");
  expect(html).toContain('aria-label="Call Ada Lovelace"');
  expect(html).toContain('aria-label="Edit Ada Lovelace"');
  expect(html).toContain('aria-label="Delete Ada Lovelace"');
});

test("a search with no match says so, and one that matches filters the list", () => {
  expect(render([ada], "zzz")).toContain("No contacts match your search.");
  expect(render([ada], "lovelace")).toContain("Ada Lovelace");
});

test("a failed save is shown", () => {
  expect(render([ada], "", true)).toContain('role="alert"');
  expect(render([ada], "", false)).not.toContain('role="alert"');
});

test("operators say they are not available instead of showing sample people", () => {
  const html = renderToStaticMarkup(
    <LanguageProvider>
      <OperatorsUnavailable />
    </LanguageProvider>,
  );
  expect(html).toContain("Operator status is not available");
  expect(html).not.toContain("Sarah Ndio");
});

test("every new wording is translated into French, Spanish and German", () => {
  for (const text of [
    "Add contact",
    "Kept on this computer only.",
    "Your contacts could not be saved on this computer.",
    "Number",
    "Email (optional)",
    "Note (optional)",
    "Enter a name of up to 80 characters.",
    "Enter a phone number, such as +44 20 7946 0000 or 1005.",
    "Save contact",
    "No contacts yet",
    "Add a contact to call it in one click.",
    "No contacts match your search.",
    "Confirm delete",
    "Edit",
    "Delete",
    "Operator status is not available",
    "Who is online and how many calls wait in a queue come from your phone system, which does not provide them to this app yet.",
  ]) {
    for (const lang of ["fr", "es", "de"] as const)
      expect(translations[text]?.[lang]).toBeTruthy();
  }
});

test("favorites are listed first, under their own heading", () => {
  const zed: Contact = { ...ada, id: "z", name: "Zed", favorite: true };
  const html = render([ada, zed]);
  expect(html).toContain("Favorites");
  expect(html.indexOf("Zed")).toBeLessThan(html.indexOf("Ada Lovelace"));
  expect(html).toContain('aria-pressed="true"');
  expect(render([ada])).not.toContain("Favorites");
});
