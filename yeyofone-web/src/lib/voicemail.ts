export type Voicemail = { fresh: number; saved: number };

/** Reads a message-summary body (RFC 3842). Null when it is something else. */
export function parseSummary(body: string): Voicemail | null {
  const waiting = body.match(/^Messages-Waiting\s*:\s*(yes|no)/im)?.[1]?.toLowerCase();
  if (!waiting) return null;
  const counts = body.match(/^Voice-Message\s*:\s*(\d+)\s*\/\s*(\d+)/im);
  if (counts) return { fresh: Number(counts[1]), saved: Number(counts[2]) };
  return { fresh: waiting === "yes" ? 1 : 0, saved: 0 };
}
