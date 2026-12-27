import { useEffect, useState } from "react";
import { useLanguage } from "./i18n";
import { readCallQuality, worstCall, type CallQuality } from "./callQuality";
import "./call-quality.css";

const LABELS = {
  good: "Connection: good",
  fair: "Connection: fair",
  poor: "Connection: poor",
} as const;

/** Signal bars for the audio of the given connected calls; nothing until there are figures. */
export function CallQualityBadge({
  ids,
  compact = false,
}: {
  ids: string[];
  // Bars only, for the minimized call bar; the words stay available to screen readers.
  compact?: boolean;
}) {
  const { t } = useLanguage();
  const [rows, setRows] = useState<CallQuality[]>([]);
  const key = ids.join(" ");
  useEffect(() => {
    setRows([]);
    if (!key) return;
    let active = true;
    let timer: ReturnType<typeof setTimeout>;
    async function poll() {
      const next = await readCallQuality(key.split(" ")).catch(() => []);
      if (!active) return;
      setRows(next);
      timer = setTimeout(() => void poll(), 2000);
    }
    void poll();
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [key]);

  const worst = worstCall(rows);
  if (!worst) return null;
  const { rating, quality } = worst;
  const details = [
    quality.roundTripMs === null
      ? null
      : `${t("Round trip")}: ${quality.roundTripMs} ms`,
    quality.jitterMs === null ? null : `${t("Jitter")}: ${quality.jitterMs} ms`,
    quality.lossPercent === null
      ? null
      : `${t("Lost")}: ${quality.lossPercent.toFixed(1)}%`,
  ].filter(Boolean);
  const description = [t(LABELS[rating]), ...details].join(" · ");
  return (
    <span
      className={`call-quality call-quality--${rating}`}
      title={description}
      role="img"
      aria-label={description}
    >
      <span className="call-quality__bars" aria-hidden="true">
        <i />
        <i />
        <i />
      </span>
      {!compact && <span aria-hidden="true">{t(LABELS[rating])}</span>}
    </span>
  );
}
