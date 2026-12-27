import { useEffect, useState } from "react";
import { useLanguage } from "./i18n";
import {
  applyAudioChoice,
  listAudioDevices,
  loadAudioChoice,
  saveAudioChoice,
  type AudioChoice,
  type AudioDevice,
} from "./audioDevices";

/** Sends the saved microphone and speaker to the call engine when the app opens. */
export function useApplyAudioDevices() {
  useEffect(() => {
    void applyAudioChoice(loadAudioChoice());
  }, []);
}

export function AudioDeviceSettings() {
  const { t } = useLanguage();
  const [choice, setChoice] = useState(loadAudioChoice);
  const [devices, setDevices] = useState<AudioDevice[]>([]);
  const [failed, setFailed] = useState(false);
  // Headsets come and go, so keep the list current while Settings is open.
  useEffect(() => {
    let active = true;
    const refresh = () =>
      listAudioDevices()
        .then((list) => active && setDevices(list))
        .catch(() => {});
    void refresh();
    const timer = setInterval(() => void refresh(), 3000);
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, []);
  async function change(next: AudioChoice) {
    setChoice(next);
    saveAudioChoice(next);
    setFailed(!(await applyAudioChoice(next)));
  }
  const picker = (key: keyof AudioChoice, label: string) => {
    const names = [
      ...new Set(devices.filter((d) => d[key]).map((d) => d.name)),
    ];
    const chosen = choice[key];
    return (
      <label>
        {t(label)}
        <select
          value={chosen}
          onChange={(e) => void change({ ...choice, [key]: e.target.value })}
        >
          <option value="">{t("System default")}</option>
          {chosen && !names.includes(chosen) && (
            <option value={chosen}>
              {chosen} ({t("not connected")})
            </option>
          )}
          {names.map((name) => (
            <option key={name} value={name}>
              {name}
            </option>
          ))}
        </select>
      </label>
    );
  };
  return (
    <div className="audio-device-setting">
      {picker("input", "Microphone")}
      {picker("output", "Speaker")}
      <p>
        {t(
          "Used for calls and the ringtone. If the device is not connected, the system default is used.",
        )}
      </p>
      {failed && (
        <p role="alert">
          {t("The call engine did not accept the change. Try again.")}
        </p>
      )}
    </div>
  );
}
