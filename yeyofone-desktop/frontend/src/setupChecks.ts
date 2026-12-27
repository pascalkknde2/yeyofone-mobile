import type { RegistrationState } from "./registration";

export type SetupCheck = {
  kind: "registration" | "microphone";
  state: "pass" | "fail" | "waiting";
  label: string;
};

/**
 * What must be true before an echo call is worth placing. A registration still connecting is
 * waiting, not a failure. `microphones` is null while the call engine hasn't listed devices.
 */
export function setupChecks(
  registration: RegistrationState | undefined,
  microphones: number | null,
): SetupCheck[] {
  const account: SetupCheck =
    registration === "registered" || registration === "refreshing"
      ? { kind: "registration", state: "pass", label: "Account registered" }
      : registration === undefined || registration === "registering"
        ? { kind: "registration", state: "waiting", label: "Connecting…" }
        : {
            kind: "registration",
            state: "fail",
            label: "Account not registered. Check it under Settings.",
          };
  const microphone: SetupCheck =
    microphones === null
      ? {
          kind: "microphone",
          state: "waiting",
          label: "Looking for a microphone…",
        }
      : microphones > 0
        ? { kind: "microphone", state: "pass", label: "Microphone found" }
        : { kind: "microphone", state: "fail", label: "No microphone found" };
  return [account, microphone];
}

export const readyForEchoCall = (checks: SetupCheck[]) =>
  checks.every((c) => c.state === "pass");
