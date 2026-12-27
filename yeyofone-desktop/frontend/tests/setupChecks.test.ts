import { describe, expect, test } from "bun:test";
import { readyForEchoCall, setupChecks } from "../src/setupChecks";

describe("test your setup", () => {
  test("is ready once registered with a microphone", () => {
    expect(readyForEchoCall(setupChecks("registered", 1))).toBe(true);
    expect(readyForEchoCall(setupChecks("refreshing", 2))).toBe(true);
  });
  test("waits while connecting rather than failing", () => {
    expect(setupChecks("registering", null).map((c) => c.state)).toEqual([
      "waiting",
      "waiting",
    ]);
  });
  test("blocks the call on a failed account or missing microphone", () => {
    expect(setupChecks("failed", 0).map((c) => c.state)).toEqual([
      "fail",
      "fail",
    ]);
    expect(readyForEchoCall(setupChecks("registered", 0))).toBe(false);
  });
});
