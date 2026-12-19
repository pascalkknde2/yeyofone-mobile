import { useState } from "react";
import { useLanguage } from "./i18n";
import {
  FORWARD_KINDS,
  validDestination,
  type ForwardKind,
  type ForwardingExtension,
} from "./pbx";

const LABELS: Record<ForwardKind, [string, string]> = {
  all: ["All calls", "Every call to this extension goes to the number below."],
  busy: ["When busy", "Used when this extension is already on a call."],
  no_answer: ["When not answered", "Used when nobody picks up in time."],
  unreachable: [
    "When unreachable",
    "Used when no phone is registered for this extension.",
  ],
};
const RING_CHOICES = [10, 15, 20, 30, 45, 60, 90];

/** Where the PBX sends an extension's calls. These rules live on the PBX, so they keep working
 * when this computer is off. */
export function Forwarding({
  items,
  busy,
  onSet,
}: {
  items: ForwardingExtension[];
  busy: string;
  onSet: (
    extension: string,
    kind: ForwardKind,
    destination: string,
    ringSeconds?: number,
  ) => void;
}) {
  const { t } = useLanguage();
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [rings, setRings] = useState<Record<string, number>>({});

  if (items.length === 0)
    return (
      <p className="ai-empty">{t("No extensions are linked to your user.")}</p>
    );
  return (
    <>
      <p className="ai-settings__note">
        {t(
          "These rules are kept on your PBX, so they keep working when this computer is off. Forwarding all calls turns off do not disturb and hot desk for that extension.",
        )}
      </p>
      {items.map((item) => (
        <section key={item.extension} className="forwarding-extension">
          <h2>
            {t("Extension")} {item.extension}
          </h2>
          {item.doNotDisturb && (
            <p className="ai-error" role="status">
              {t("Do not disturb is on for this extension.")}
            </p>
          )}
          {item.followMe && (
            <p className="ai-settings__note" role="status">
              {t("This extension is also ringing a desk (hot desk).")}
            </p>
          )}
          <ul className="live-list">
            {FORWARD_KINDS.map((kind) => {
              const key = `${item.extension}:${kind}`;
              const rule = item.rules[kind];
              const draft = drafts[key] ?? rule.destination;
              const ring = rings[key] ?? item.ringSeconds;
              const ringChanged =
                kind === "no_answer" && ring !== item.ringSeconds;
              const valid = validDestination(draft) && draft !== item.extension;
              const changed =
                draft !== rule.destination || !rule.enabled || ringChanged;
              const [label, hint] = LABELS[kind];
              return (
                <li key={key} className="live-row forwarding-rule">
                  <span
                    className={`live-dot ${rule.enabled ? "live-dot--talking" : ""}`}
                  />
                  <div>
                    <strong>{t(label)}</strong>
                    <small>
                      {rule.enabled
                        ? `${t("Forwarding to")} ${rule.destination}`
                        : t("Off")}{" "}
                      · {t(hint)}
                    </small>
                  </div>
                  <input
                    aria-label={`${t(label)}: ${t("Forward to")}`}
                    placeholder={t("Number or extension")}
                    inputMode="tel"
                    maxLength={33}
                    value={draft}
                    onChange={(e) =>
                      setDrafts((old) => ({
                        ...old,
                        [key]: e.target.value.replace(/[^+0-9*]/g, ""),
                      }))
                    }
                  />
                  {kind === "no_answer" && (
                    <select
                      aria-label={t("Ring for")}
                      value={ring}
                      onChange={(e) =>
                        setRings((old) => ({
                          ...old,
                          [key]: Number(e.target.value),
                        }))
                      }
                    >
                      {[...new Set([...RING_CHOICES, item.ringSeconds])]
                        .sort((a, b) => a - b)
                        .map((s) => (
                          <option key={s} value={s}>
                            {s} {t("seconds")}
                          </option>
                        ))}
                    </select>
                  )}
                  <button
                    className="ai-row-button"
                    disabled={busy === key || !valid || !changed}
                    onClick={() =>
                      onSet(
                        item.extension,
                        kind,
                        draft,
                        kind === "no_answer" ? ring : undefined,
                      )
                    }
                  >
                    {t(rule.enabled ? "Update" : "Turn on")}
                  </button>
                  {rule.enabled && (
                    <button
                      className="ai-row-button ai-button--quiet"
                      disabled={busy === key}
                      onClick={() => {
                        setDrafts((old) => ({ ...old, [key]: "" }));
                        onSet(item.extension, kind, "");
                      }}
                    >
                      {t("Turn off")}
                    </button>
                  )}
                </li>
              );
            })}
          </ul>
        </section>
      ))}
    </>
  );
}
