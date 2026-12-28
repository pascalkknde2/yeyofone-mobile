import { nameFor, type Data } from "@/lib/store";
import { card, clock, secondary } from "./ui";

export default function History({ data, ready, onCall }: { data: Data; ready: boolean; onCall: (number: string) => void }) {
  if (!data.history.length) return <p className="text-slate-500">No calls yet.</p>;
  return (
    <ul className={`${card} divide-y divide-slate-200 dark:divide-slate-800`}>
      {data.history.map((entry) => {
        const missed = entry.direction === "incoming" && !entry.answered;
        return (
          <li key={entry.id} className="flex items-center gap-3 p-3">
            <span aria-hidden="true">{entry.direction === "incoming" ? "↙" : "↗"}</span>
            <div className="min-w-0 flex-1">
              <p className={`truncate font-medium ${missed ? "text-red-600" : ""}`}>{nameFor(data, entry.number, entry.name)}</p>
              <p className="text-xs text-slate-500">
                {missed ? "Missed" : entry.answered ? clock(entry.seconds) : "Not connected"} · {new Date(entry.startedAt).toLocaleString()}
              </p>
            </div>
            <button className={secondary} disabled={!ready} onClick={() => onCall(entry.number)}>Call</button>
          </li>
        );
      })}
    </ul>
  );
}
