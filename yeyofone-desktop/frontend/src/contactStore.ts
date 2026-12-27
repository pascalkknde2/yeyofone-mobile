// Contacts kept on this computer. A phone system directory is a separate source (not built).

export type Contact = {
  id: string;
  name: string;
  number: string;
  email: string;
  note: string;
  /** Pinned to the top of the contacts page. */
  favorite?: boolean;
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
    ...(input.favorite ? { favorite: true } : {}),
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

export function toggleFavorite(list: Contact[], id: string): Contact[] {
  return list.map((c) => {
    if (c.id !== id) return c;
    const { favorite, ...rest } = c;
    return favorite ? rest : { ...rest, favorite: true };
  });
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
    ...(v.favorite === true ? { favorite: true } : {}),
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

/** A number reduced for comparing: no spaces or punctuation. Null when it is not a number (a name, an empty value). */
export function partyKey(party: string | null | undefined): string | null {
  const key = dialNumber((party ?? "").trim());
  return /^\+?[0-9*#]{1,40}$/.test(key) ? key : null;
}

let cache: { raw: string | null; names: Map<string, string> } | null = null;

function names(): Map<string, string> {
  let raw: string | null = null;
  try {
    raw =
      typeof localStorage === "undefined" ? null : localStorage.getItem(KEY);
  } catch {
    return new Map();
  }
  if (cache?.raw === raw) return cache.names;
  const map = new Map<string, string>();
  for (const contact of loadContacts()) {
    const key = partyKey(contact.number);
    // The first contact saved with a number keeps it, so the name shown does not flip around.
    if (key && !map.has(key)) map.set(key, contact.name);
  }
  cache = { raw, names: map };
  return map;
}

/** The saved contact's name for a caller or destination, or null when there is none. */
export function contactNameFor(
  party: string | null | undefined,
): string | null {
  const key = partyKey(party);
  return key ? (names().get(key) ?? null) : null;
}

/** What to show for a number in a list: the saved contact's name, else the number as it came. */
export function shownParty(party: string): string {
  return contactNameFor(party) ?? party;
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
