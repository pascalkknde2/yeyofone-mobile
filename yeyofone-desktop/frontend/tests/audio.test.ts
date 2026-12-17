import { test, expect } from "bun:test";
import { Resampler, encodeWav, level, SPEECH_RATE } from "../src/audio";
import {
  dictationText,
  extensionOf,
  parseTranscribed,
} from "../src/transcription";

function tone(rate: number, seconds: number, hz = 440, amp = 0.5) {
  return Float32Array.from(
    { length: rate * seconds },
    (_, i) => Math.sin((i / rate) * hz * Math.PI * 2) * amp,
  );
}

test("audio at any rate becomes 16 kHz samples, however it is chunked", () => {
  for (const rate of [48_000, 44_100, 32_000, 16_000]) {
    const input = tone(rate, 2);
    const whole = new Resampler(rate).push(input);
    expect(Math.abs(whole.length - 2 * SPEECH_RATE)).toBeLessThanOrEqual(1);
    // Feeding it in odd-sized pieces gives the same samples.
    const parts = new Resampler(rate);
    const pieces: number[] = [];
    for (let at = 0; at < input.length; at += 4096) {
      pieces.push(...parts.push(input.subarray(at, at + 4096)));
    }
    expect(pieces).toEqual([...whole]);
  }
});

test("resampling keeps a tone's loudness and clips out-of-range input", () => {
  const out = new Resampler(48_000).push(tone(48_000, 1, 440, 0.5));
  const peak = Math.max(...out.map(Math.abs));
  expect(peak).toBeGreaterThan(0.45 * 32767);
  expect(peak).toBeLessThanOrEqual(0.5 * 32767 + 50);
  const loud = new Resampler(16_000).push(Float32Array.from([5, -5, 0.5]));
  expect([...loud]).toEqual([32767, -32767, Math.round(0.5 * 32767)]);
});

test("a WAV file has a valid 16-bit mono header around the samples", () => {
  const wav = encodeWav([Int16Array.from([1, -2]), Int16Array.from([3])]);
  const view = new DataView(wav.buffer);
  const text = (at: number) => String.fromCharCode(...wav.subarray(at, at + 4));
  expect([text(0), text(8), text(12), text(36)]).toEqual([
    "RIFF",
    "WAVE",
    "fmt ",
    "data",
  ]);
  expect(wav.length).toBe(44 + 6);
  expect(view.getUint32(4, true)).toBe(36 + 6);
  expect(view.getUint32(24, true)).toBe(16_000);
  expect(view.getUint16(22, true)).toBe(1);
  expect(view.getUint16(34, true)).toBe(16);
  expect(view.getUint32(40, true)).toBe(6);
  expect([
    view.getInt16(44, true),
    view.getInt16(46, true),
    view.getInt16(48, true),
  ]).toEqual([1, -2, 3]);
  expect(encodeWav([]).length).toBe(44);
});

test("level meter is 0 for silence and capped at 1", () => {
  expect(level(new Float32Array(0))).toBe(0);
  expect(level(new Float32Array(100))).toBe(0);
  expect(level(Float32Array.from({ length: 100 }, () => 1))).toBe(1);
});

test("file types and transcripts are read defensively", () => {
  expect(extensionOf("Team call.M4A")).toBe("m4a");
  expect(extensionOf("noextension")).toBe("");
  expect(extensionOf("archive.tar.gz")).toBe("gz");
  expect(extensionOf("weird.waytoolong")).toBe("");
  expect(parseTranscribed({})).toBeNull();
  const parsed = parseTranscribed({
    segments: [
      { speaker: "x", startMs: -5, endMs: 900, text: "Hello" },
      { speaker: "you", startMs: 1, endMs: 2, text: "" },
      "junk",
    ],
    durationMs: 1500,
    model: "base",
  })!;
  expect(parsed.segments).toEqual([
    { speaker: "unknown", startMs: 0, endMs: 900, text: "Hello" },
  ]);
  expect(
    dictationText([
      ...parsed.segments,
      { ...parsed.segments[0]!, text: " World " },
    ]),
  ).toBe("Hello World");
});
