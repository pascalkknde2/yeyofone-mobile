import type { Account } from "./useAccounts";

// "Name · 1005", without repeating the extension when the name already has it.
export function accountName(account: Pick<Account, "label" | "username">) {
  const { label, username } = account;
  return label.split(/[^\w.+*#-]+/).includes(username)
    ? label
    : `${label} · ${username}`;
}
