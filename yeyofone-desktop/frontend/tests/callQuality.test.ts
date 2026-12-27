import { describe, expect, test } from "bun:test";
import { rateCall, worstCall, type CallQuality } from "../src/callQuality";

const call = (over: Partial<CallQuality> = {}): CallQuality => ({
  id: "a",
  roundTripMs: null,
  jitterMs: null,
  lossPercent: null,
  ...over,
});

describe("call quality", () => {
  test("says nothing until a figure is known", () => {
    expect(rateCall(call())).toBeNull();
    expect(worstCall([call()])).toBeNull();
  });
  test("uses the phone apps' thresholds", () => {
    expect(rateCall(call({ lossPercent: 1 }))).toBe("good");
    expect(rateCall(call({ lossPercent: 1.1 }))).toBe("fair");
    expect(rateCall(call({ jitterMs: 31 }))).toBe("fair");
    expect(rateCall(call({ roundTripMs: 401 }))).toBe("poor");
    expect(rateCall(call({ lossPercent: 5.1 }))).toBe("poor");
  });
  test("reports the worst of several calls", () => {
    const rows = [
      call({ jitterMs: 5 }),
      call({ id: "b", lossPercent: 9 }),
      call({ id: "c" }),
    ];
    expect(worstCall(rows)?.quality.id).toBe("b");
  });
});
