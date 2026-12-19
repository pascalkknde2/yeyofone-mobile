// Contacts kept on this computer. A phone system directory is a separate source (not built).

export type Contact = {
  id: string;
  name: string;
  number: string;
  email: string;
  note: string;
};

export type ContactInput = Omit<Contact, "id">;

const KEY = "yeyofone.contacts";
const MAX = 2000;

export type ContactProblem = "name" | "number";

/** Digits with the usual separators, and the dial characters + * #. */
const NUMBER = /^\+?[0-9*#()\-. ]{1,40}$/;

export function checkContact(input: ContactInput): ContactProblem | null {
  if (!input.name.trim() || input.name.trim().length > 80) return "name";
  const number = input.number.trim();
  if (!NUMBER.test(number) || !/[0-9*#]/.test(number)) return "number";
  return null;
}

/** What is passed to the dialer: the number without spacing or punctuation. */
export function dialNumber(number: string): string {
  return number.replace(/[\s().-]/g, "");
}

function clean(input: ContactInput): ContactInput {
  return {
    name: input.name.trim(),
    number: input.number.trim(),
    email: input.email.trim().slice(0, 120),
    note: input.note.trim().slice(0, 300),
  };
}

export function sortContacts(list: Contact[]): Contact[] {
  return [...list].sort((a, b) =>
    a.name.localeCompare(b.name, undefined, { sensitivity: "base" }),
  );
}

export function addContact(
  list: Contact[],
  input: ContactInput,
  id: string,
): Contact[] {
  if (checkContact(input) || list.length >= MAX) return list;
  return sortContacts([...list, { id, ...clean(input) }]);
}

export function updateContact(
  list: Contact[],
  id: string,
  input: ContactInput,
): Contact[] {
  if (checkContact(input) || !list.some((c) => c.id === id)) return list;
  return sortContacts(
    list.map((c) => (c.id === id ? { id, ...clean(input) } : c)),
  );
}

export function removeContact(list: Contact[], id: string): Contact[] {
  return list.filter((c) => c.id !== id);
}

/** Matches the name, the number (also without separators), the email or the note. */
export function searchContacts(list: Contact[], query: string): Contact[] {
  const q = query.trim().toLowerCase();
  if (!q) return list;
  const digits = dialNumber(q);
  return list.filter(
    (c) =>
      c.name.toLowerCase().includes(q) ||
      c.email.toLowerCase().includes(q) ||
      c.note.toLowerCase().includes(q) ||
      c.number.toLowerCase().includes(q) ||
      (digits !== "" && dialNumber(c.number).includes(digits)),
  );
}

function asContact(value: unknown): Contact | null {
  if (typeof value !== "object" || value === null) return null;
  const v = value as Record<string, unknown>;
  if (typeof v.id !== "string" || typeof v.name !== "string") return null;
  if (typeof v.number !== "string") return null;
  const contact: Contact = {
    id: v.id,
    name: v.name,
    number: v.number,
    email: typeof v.email === "string" ? v.email : "",
    note: typeof v.note === "string" ? v.note : "",
  };
  return checkContact(contact) ? null : contact;
}

/** Reads the saved list. A damaged or missing entry gives an empty list, never an error. */
export function loadContacts(): Contact[] {
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    const seen = new Set<string>();
    const list: Contact[] = [];
    for (const item of parsed.slice(0, MAX)) {
      const contact = asContact(item);
      if (contact && !seen.has(contact.id)) {
        seen.add(contact.id);
        list.push(contact);
      }
    }
    return sortContacts(list);
  } catch {
    return [];
  }
}

/** Returns false when the list could not be saved, so the page can say so. */
export function saveContacts(list: Contact[]): boolean {
  try {
    localStorage.setItem(KEY, JSON.stringify(list));
    return true;
  } catch {
    return false;
  }
}
