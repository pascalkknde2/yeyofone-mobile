/** One series of bars: hover or focus a bar for its value; the table holds the same numbers. */
export default function BarChart({ title, rows }: { title: string; rows: { label: string; tick: string; value: number }[] }) {
  const top = Math.max(1, ...rows.map((r) => r.value));
  const max = top <= 4 ? 4 : Math.ceil(top / 4) * 4;
  return (
    <section className="rounded-3xl bg-panel p-5">
      <h3 className="font-bold text-navy">{title}</h3>
      <div className="mt-6 flex gap-2">
        <div className="flex h-40 flex-col justify-between text-right text-xs text-slate-500">
          <span className="-translate-y-2">{max}</span>
          <span>{max / 2}</span>
          <span className="translate-y-2">0</span>
        </div>
        <div className="min-w-0 flex-1">
          <div className="relative h-40">
            {[0, 50, 100].map((at) => (
              <div key={at} className="absolute inset-x-0 border-t border-slate-200" style={{ top: `${at}%` }} />
            ))}
            <ul className="absolute inset-0 flex items-end gap-0.5">
              {rows.map((row, i) => (
                <li key={row.label} tabIndex={0} aria-label={`${row.label}: ${row.value}`} className="group relative flex h-full flex-1 items-end justify-center rounded outline-navy">
                  <span className="w-full max-w-6 rounded-t bg-navy group-hover:bg-[#4a66c4]" style={{ height: `${(row.value / max) * 100}%` }} />
                  <span className={`pointer-events-none absolute bottom-full z-10 mb-1 hidden rounded-lg bg-slate-900 px-2 py-1 text-xs whitespace-nowrap text-white group-hover:block group-focus:block ${i < rows.length / 2 ? "left-0" : "right-0"}`}>
                    {row.label}: {row.value}
                  </span>
                </li>
              ))}
            </ul>
          </div>
          <div className="mt-2 flex gap-0.5 text-xs text-slate-500">
            {rows.map((row) => (
              <span key={row.label} className="flex flex-1 justify-center whitespace-nowrap">{row.tick}</span>
            ))}
          </div>
        </div>
      </div>
      <details className="mt-3 text-sm">
        <summary className="cursor-pointer text-slate-500">Show table</summary>
        <table className="mt-2 w-full max-w-xs">
          <tbody>
            {rows.map((row) => (
              <tr key={row.label}>
                <th scope="row" className="py-0.5 text-left font-normal text-slate-500">{row.label}</th>
                <td className="text-right tabular-nums">{row.value}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </details>
    </section>
  );
}
