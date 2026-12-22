import { useCallback, useEffect, useState } from "react";
import { pbxCommand } from "./pbx";
import {
  loadMeetingPage,
  parseMeetings,
  type ScheduledMeeting,
} from "./meeting";

/** The scheduled meetings from the PBX, refreshed every minute while the page is shown. */
export function useMeetings() {
  const [meetings, setMeetings] = useState<ScheduledMeeting[] | null>(null);
  const [failed, setFailed] = useState(false);
  const load = useCallback(() => {
    pbxCommand("meetings")
      .then((data) => {
        setMeetings(parseMeetings(data));
        setFailed(false);
      })
      .catch(() => setFailed(true));
  }, []);
  useEffect(() => {
    void loadMeetingPage();
    load();
    const timer = setInterval(load, 60_000);
    return () => clearInterval(timer);
  }, [load]);
  return { meetings, failed, reload: load };
}
