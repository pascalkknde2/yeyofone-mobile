import { useState } from "react";
import { useLanguage } from "./i18n";
import type { RingGroup } from "./pbx";
import {
  STRATEGIES,
  blankDestination,
  changed,
  checkDraft,
  draftFrom,
  draftPayload,
  type DraftProblem,
  type RingGroupDraft,
} from "./ringGroups";

const PROBLEMS: Record<DraftProblem, string> = {
  number: "A destination is a number or extension (digits, *, # or +).",
  delay: "Delay is 0 to 300 seconds.",
  timeout: "Ring time is 5 to 300 seconds.",
  duplicate: "Each destination can be listed only once.",
  many: "A ring group can have up to 30 destinations.",
  strategy: "Choose how the group rings.",
};

const STRATEGY_LABEL: Record<string, string> = {
  simultaneous: "Ring all at once",
  sequence: "Ring one after another",
  enterprise: "Enterprise (all at once, each with its own delay)",
  rollover: "Rollover (next only if busy or unavailable)",
  random: "Ring one at random",
};

/** Change how a ring group rings and who it rings. Saving replaces the group's list on the PBX. */
export function RingGroupEditor({
  group,
  busy,
  onSave,
  onCancel,
}: {
  group: RingGroup;
  busy: boolean;
  onSave: (payload: ReturnType<typeof draftPayload>) => void;
  onCancel: () => void;
}) {
  const { t } = useLanguage();
  const [draft, setDraft] = useState<RingGroupDraft>(() => draftFrom(group));
  const problem = checkDraft(draft);
  const dirty = changed(group, draft);
  const update = (
    index: number,
    patch: Partial<RingGroupDraft["destinations"][number]>,
  ) =>
    setDraft({
      ...draft,
      destinations: draft.destinations.map((d, i) =>
        i === index ? { ...d, ...patch } : d,
      ),
    });

  return (
    <div className="ring-editor">
      <label className="ring-editor__strategy">
        {t("How it rings")}
        <select
          value={draft.strategy}
          onChange={(e) => setDraft({ ...draft, strategy: e.target.value })}
        >
          {!(STRATEGIES as readonly string[]).includes(draft.strategy) && (
            <option value={draft.strategy}>{draft.strategy || "—"}</option>
          )}
          {STRATEGIES.map((s) => (
            <option key={s} value={s}>
              {t(STRATEGY_LABEL[s])}
            </option>
          ))}
        </select>
      </label>

      {draft.destinations.length === 0 && (
        <p className="ai-empty">{t("No destinations")}</p>
      )}
      {draft.destinations.map((d, index) => (
        <div key={index} className="ring-editor__row">
          <input
            aria-label={t("Number or extension")}
            placeholder={t("Number or extension")}
            value={d.number}
            maxLength={32}
            onChange={(e) => update(index, { number: e.target.value })}
          />
          <label>
            {t("Delay (s)")}
            <input
              type="number"
              min={0}
              max={300}
              value={d.delay}
              onChange={(e) => update(index, { delay: e.target.value })}
            />
          </label>
          <label>
            {t("Ring time (s)")}
            <input
              type="number"
              min={5}
              max={300}
              value={d.timeout}
              onChange={(e) => update(index, { timeout: e.target.value })}
            />
          </label>
          <label className="ring-editor__on">
            <input
              type="checkbox"
              checked={d.enabled}
              onChange={(e) => update(index, { enabled: e.target.checked })}
            />
            {t("On")}
          </label>
          <button
            className="ai-row-button"
            onClick={() =>
              setDraft({
                ...draft,
                destinations: draft.destinations.filter((_, i) => i !== index),
              })
            }
          >
            {t("Remove")}
          </button>
        </div>
      ))}

      <div className="ring-editor__actions">
        <button
          className="ai-row-button"
          disabled={draft.destinations.length >= 30}
          onClick={() =>
            setDraft({
              ...draft,
              destinations: [...draft.destinations, blankDestination()],
            })
          }
        >
          {t("Add destination")}
        </button>
        <span />
        <button className="ai-row-button" onClick={onCancel}>
          {t("Cancel")}
        </button>
        <button
          className="ai-row-button"
          disabled={busy || !dirty || problem !== null}
          onClick={() => onSave(draftPayload(draft))}
        >
          {t("Save")}
        </button>
      </div>
      {problem && dirty && (
        <p className="ai-settings__note ring-editor__problem">
          {t(PROBLEMS[problem])}
        </p>
      )}
    </div>
  );
}
