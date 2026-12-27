import { expect, test } from "bun:test";
import {
  toggleFavorite,
  updateContact,
  type Contact,
} from "../src/contactStore";

const ada: Contact = {
  id: "a",
  name: "Ada",
  number: "1005",
  email: "",
  note: "",
};

test("a favorite is pinned and unpinned", () => {
  const pinned = toggleFavorite([ada], "a");
  expect(pinned[0]!.favorite).toBe(true);
  expect(toggleFavorite(pinned, "a")[0]!.favorite).toBeUndefined();
});

test("editing a favorite keeps it pinned", () => {
  const pinned = toggleFavorite([ada], "a");
  const edited = updateContact(pinned, "a", { ...pinned[0]!, name: "Ada L" });
  expect(edited[0]).toMatchObject({ name: "Ada L", favorite: true });
});
