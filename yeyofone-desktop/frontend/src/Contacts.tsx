import { useState } from "react";
import { useLanguage } from "./i18n";
import {
  addContact,
  checkContact,
  dialNumber,
  loadContacts,
  removeContact,
  saveContacts,
  searchContacts,
  updateContact,
  type Contact,
  type ContactInput,
  type ContactProblem,
} from "./contactStore";
import "./contactPage.css";

const empty: ContactInput = { name: "", number: "", email: "", note: "" };

export function ContactsView({
  contacts,
  search,
  saveFailed,
  onSave,
  onRemove,
  onCall,
}: {
  contacts: Contact[];
  search: string;
  saveFailed: boolean;
  onSave: (id: string | null, input: ContactInput) => void;
  onRemove: (id: string) => void;
  onCall: (number: string) => void;
}) {
  const { t } = useLanguage();
  // null = no form; "new" = adding; otherwise the id being edited.
  const [editing, setEditing] = useState<string | null>(null);
  const [draft, setDraft] = useState<ContactInput>(empty);
  const [problem, setProblem] = useState<ContactProblem | null>(null);
  const [confirming, setConfirming] = useState<string | null>(null);
  const shown = searchContacts(contacts, search);

  function open(id: string | null) {
    const found = contacts.find((c) => c.id === id);
    setDraft(found ? { ...found } : empty);
    setEditing(id ?? "new");
    setProblem(null);
  }
  function submit() {
    const found = checkContact(draft);
    setProblem(found);
    if (found) return;
    onSave(editing === "new" ? null : editing, draft);
    setEditing(null);
  }
  return (
    <section className="contacts-page">
      <div className="contacts-head">
        <h1>{t("Contacts")}</h1>
        <button type="button" className="ws-button" onClick={() => open(null)}>
          {t("Add contact")}
        </button>
      </div>
      <p className="ws-note">{t("Kept on this computer only.")}</p>
      {saveFailed && (
        <p role="alert" className="ws-alert">
          {t("Your contacts could not be saved on this computer.")}
        </p>
      )}
      {editing !== null && (
        <form
          className="contact-form"
          onSubmit={(event) => {
            event.preventDefault();
            submit();
          }}
        >
          <label>
            {t("Name")}
            <input
              value={draft.name}
              maxLength={80}
              aria-invalid={problem === "name"}
              onChange={(e) => setDraft({ ...draft, name: e.target.value })}
            />
          </label>
          <label>
            {t("Number")}
            <input
              value={draft.number}
              inputMode="tel"
              aria-invalid={problem === "number"}
              onChange={(e) => setDraft({ ...draft, number: e.target.value })}
            />
          </label>
          <label>
            {t("Email (optional)")}
            <input
              value={draft.email}
              type="email"
              onChange={(e) => setDraft({ ...draft, email: e.target.value })}
            />
          </label>
          <label>
            {t("Note (optional)")}
            <input
              value={draft.note}
              onChange={(e) => setDraft({ ...draft, note: e.target.value })}
            />
          </label>
          {problem && (
            <p role="alert" className="ws-alert">
              {problem === "name"
                ? t("Enter a name of up to 80 characters.")
                : t("Enter a phone number, such as +44 20 7946 0000 or 1005.")}
            </p>
          )}
          <div className="contact-form-actions">
            <button type="submit" className="ws-button">
              {t("Save contact")}
            </button>
            <button type="button" onClick={() => setEditing(null)}>
              {t("Cancel")}
            </button>
          </div>
        </form>
      )}
      {contacts.length === 0 ? (
        <div className="ws-empty">
          <h2>{t("No contacts yet")}</h2>
          <p>{t("Add a contact to call it in one click.")}</p>
        </div>
      ) : shown.length === 0 ? (
        <p className="ws-note">{t("No contacts match your search.")}</p>
      ) : (
        <ul className="contact-list">
          {shown.map((c) => (
            <li key={c.id}>
              <div className="contact-main">
                <strong>{c.name}</strong>
                <span>{c.number}</span>
                {c.email && <span>{c.email}</span>}
                {c.note && <small>{c.note}</small>}
              </div>
              <div className="contact-actions">
                <button
                  type="button"
                  className="ws-button"
                  aria-label={`${t("Call")} ${c.name}`}
                  onClick={() => onCall(dialNumber(c.number))}
                >
                  {t("Call")}
                </button>
                <button
                  type="button"
                  aria-label={`${t("Edit")} ${c.name}`}
                  onClick={() => open(c.id)}
                >
                  {t("Edit")}
                </button>
                {confirming === c.id ? (
                  <button
                    type="button"
                    className="danger"
                    aria-label={`${t("Confirm delete")} ${c.name}`}
                    onClick={() => {
                      onRemove(c.id);
                      setConfirming(null);
                    }}
                  >
                    {t("Confirm delete")}
                  </button>
                ) : (
                  <button
                    type="button"
                    aria-label={`${t("Delete")} ${c.name}`}
                    onClick={() => setConfirming(c.id)}
                  >
                    {t("Delete")}
                  </button>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

export function ContactsPage({
  search,
  onCall,
}: {
  search: string;
  onCall: (number: string) => void;
}) {
  const [contacts, setContacts] = useState(loadContacts);
  const [saveFailed, setSaveFailed] = useState(false);
  function commit(next: Contact[]) {
    setContacts(next);
    setSaveFailed(!saveContacts(next));
  }
  return (
    <ContactsView
      contacts={contacts}
      search={search}
      saveFailed={saveFailed}
      onSave={(id, input) =>
        commit(
          id === null
            ? addContact(contacts, input, crypto.randomUUID())
            : updateContact(contacts, id, input),
        )
      }
      onRemove={(id) => commit(removeContact(contacts, id))}
      onCall={onCall}
    />
  );
}

/** Operator status and queue counts come from the phone system, which does not supply them yet. */
export function OperatorsUnavailable() {
  const { t } = useLanguage();
  return (
    <section className="contacts-page">
      <h1>{t("Operators")}</h1>
      <div className="ws-empty">
        <h2>{t("Operator status is not available")}</h2>
        <p>
          {t(
            "Who is online and how many calls wait in a queue come from your phone system, which does not provide them to this app yet.",
          )}
        </p>
      </div>
    </section>
  );
}
