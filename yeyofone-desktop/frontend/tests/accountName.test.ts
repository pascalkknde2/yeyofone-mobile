import { expect, test } from "bun:test";
import { accountName } from "../src/accountName";

test("the extension is not repeated when the name already has it", () => {
  expect(accountName({ label: "Sarah · 1005", username: "1005" })).toBe(
    "Sarah · 1005",
  );
  expect(accountName({ label: "Desk", username: "1006" })).toBe("Desk · 1006");
  expect(accountName({ label: "Room 10", username: "100" })).toBe(
    "Room 10 · 100",
  );
});
