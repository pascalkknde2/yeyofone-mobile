import { expect, test } from "bun:test";
import {
  buildReport,
  diagnose,
  type DiagnosticsAccount,
} from "../src/diagnostics";
import type { RegistrationStatus } from "../src/registration";

const status = (over: Partial<RegistrationStatus>): RegistrationStatus => ({
  accountId: "a",
  state: "failed",
  failure: null,
  sipCode: null,
  nativeCode: null,
  expiresInSeconds: null,
  attempt: 0,
  retryInSeconds: null,
  ...over,
});

test("names the cause of a failed registration", () => {
  const code = (over: Partial<RegistrationStatus>) =>
    diagnose(true, true, status(over)).code;
  expect(code({ failure: "sip_authentication" })).toBe("wrong_credentials");
  expect(code({ failure: "sip_rejected", sipCode: 404 })).toBe(
    "unknown_extension",
  );
  expect(code({ failure: "dns" })).toBe("server_not_found");
  expect(code({ state: "registered" })).toBe("working");
});

test("turned off and offline come before other causes", () => {
  expect(diagnose(false, false, undefined).code).toBe("turned_off");
  expect(diagnose(true, false, status({ failure: "dns" })).code).toBe(
    "no_internet",
  );
});

test("the report describes the account and leaves secrets out", () => {
  const account = {
    id: "a",
    username: "1005",
    host: "pbx.example.com",
    port: 5061,
    transport: "tls",
    enabled: true,
    ice: false,
    stunServer: null,
    turnServer: "turn.example.com",
    requireSrtp: true,
    turnUsername: "turn-user-name",
  } as DiagnosticsAccount;
  const report = buildReport({
    generatedAt: new Date(0),
    build: "desktop-v1",
    online: true,
    microphone: "Headset",
    speaker: "unknown",
    accounts: [account],
    statuses: [status({ failure: "sip_authentication", sipCode: 403 })],
  });
  expect(report).toContain(
    "1005@pbx.example.com | TLS port 5061 | srtp required",
  );
  expect(report).toContain("registration: wrong_credentials (SIP 403)");
  expect(report).not.toContain("turn-user-name");
});
