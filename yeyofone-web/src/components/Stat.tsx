export default function Stat({ label, value, note, tone = "text-navy" }: { label: string; value: string | number; note?: string; tone?: string }) {
  return (
    <div className="rounded-3xl bg-panel p-5">
      <p className="text-sm text-slate-500">{label}</p>
      <p className={`mt-1 text-3xl font-extrabold tracking-tight ${tone}`}>{value}</p>
      {note && <p className="mt-1 text-xs text-slate-500">{note}</p>}
    </div>
  );
}
