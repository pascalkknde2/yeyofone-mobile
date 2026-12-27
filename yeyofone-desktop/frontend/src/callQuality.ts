import { invoke, isTauri } from "@tauri-apps/api/core";

export type CallQuality = {
  id: string;
  roundTripMs: number | null;
  jitterMs: number | null;
  lossPercent: number | null;
};

export type Rating = "good" | "fair" | "poor";

/**
 * The same thresholds as the phone apps: jitter above 30 ms and loss above 1% start to be heard;
 * loss above 5% or a round trip above 400 ms makes conversation hard. Unknown numbers don't count
 * against the call, and null means there is nothing to judge yet.
 */
export function rateCall(q: CallQuality): Rating | null {
  if (q.roundTripMs === null && q.jitterMs === null && q.lossPercent === null)
    return null;
  const rtt = q.roundTripMs ?? 0,
    jitter = q.jitterMs ?? 0,
    loss = q.lossPercent ?? 0;
  if (loss > 5 || rtt > 400 || jitter > 80) return "poor";
  if (loss > 1 || rtt > 250 || jitter > 30) return "fair";
  return "good";
}

/** The call to report when several are live: the one that sounds worst. */
export function worstCall(
  rows: CallQuality[],
): { rating: Rating; quality: CallQuality } | null {
  const order: Rating[] = ["good", "fair", "poor"];
  let worst: { rating: Rating; quality: CallQuality } | null = null;
  for (const quality of rows) {
    const rating = rateCall(quality);
    if (
      rating &&
      (!worst || order.indexOf(rating) > order.indexOf(worst.rating))
    )
      worst = { rating, quality };
  }
  return worst;
}

export async function readCallQuality(ids: string[]): Promise<CallQuality[]> {
  if (!isTauri() || !ids.length) return [];
  const requestId = crypto.randomUUID();
  const wire = await invoke<{ requestId: string; data: CallQuality[] }>(
    "conference_command",
    { request: { schemaVersion: 1, requestId, action: "quality", ids } },
  );
  return wire.requestId === requestId && Array.isArray(wire.data)
    ? wire.data
    : [];
}
