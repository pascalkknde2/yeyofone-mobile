import type { RegistrationStatus } from "./registration";

export type DiagnosticsAccount = {
  id: string;
  username: string;
  host: string;
  port: number;
  transport: string;
  enabled: boolean;
  ice: boolean;
  stunServer: string | null;
  turnServer: string | null;
  requireSrtp: boolean;
};

export type Diagnosis = {
  /** A fixed English word for the report, whatever language the app is shown in. */
  code: string;
  title: string;
  /** What to do about it; null when nothing is wrong. */
  fix: string | null;
  sipCode: number | null;
};

const CAUSES = {
  working: ["Working", null],
  turned_off: ["Turned off", "Turn the account on under SIP accounts."],
  connecting: ["Connecting…", null],
  no_internet: ["No internet", "Connect this computer to a network."],
  wrong_credentials: [
    "Wrong username or password",
    "Check the username and password with your administrator.",
  ],
  unknown_extension: [
    "Extension not found",
    "The server doesn't know this username. Check it in the account.",
  ],
  server_not_found: [
    "Server name not found",
    "Check the server address for typing mistakes.",
  ],
  server_not_answering: [
    "Server not answering",
    "Check the address and port, then try another network; some networks block calling.",
  ],
  secure_connection_failed: [
    "Secure connection failed",
    "The server's certificate or port may not suit TLS. Check the transport and port with your administrator.",
  ],
  server_refused: [
    "Server refused the account",
    "The server answered with an error. Ask your administrator.",
  ],
  settings_invalid: [
    "Settings not valid",
    "Open the account and check the server and port.",
  ],
  vault_unavailable: [
    "Password store unavailable",
    "Unlock the Keychain and try again.",
  ],
  engine_unavailable: ["Call engine unavailable", "Restart YeyoFone."],
  not_registered: [
    "Not registered",
    "Wait a moment, or turn the account off and on.",
  ],
} as const;

/** Why an account is, or isn't, registered. The same rules as the phone apps. */
export function diagnose(
  enabled: boolean,
  online: boolean,
  status: RegistrationStatus | undefined,
): Diagnosis {
  const sip = status?.sipCode ?? null;
  const cause = ((): keyof typeof CAUSES => {
    if (!enabled) return "turned_off";
    if (status?.state === "registered" || status?.state === "refreshing")
      return "working";
    // Offline explains everything else, so it comes before a failure the missing network caused.
    if (!online || status?.state === "offline") return "no_internet";
    if (status?.state === "registering") return "connecting";
    switch (status?.failure) {
      case "sip_authentication":
        return "wrong_credentials";
      case "sip_rejected":
        if (sip === 401 || sip === 403 || sip === 407)
          return "wrong_credentials";
        if (sip === 404) return "unknown_extension";
        if (sip === 408 || sip === 480 || sip === 503)
          return "server_not_answering";
        return "server_refused";
      case "dns":
        return "server_not_found";
      case "tls":
        return "secure_connection_failed";
      case "offline":
        return "no_internet";
      case "transport":
      case "timeout":
        return "server_not_answering";
      case "network_settings":
        return "settings_invalid";
      case "vault_unavailable":
        return "vault_unavailable";
      case "engine_unavailable":
        return "engine_unavailable";
      default:
        return "not_registered";
    }
  })();
  const [title, fix] = CAUSES[cause];
  return { code: cause, title, fix, sipCode: sip };
}

/**
 * A plain-text summary to send to whoever supports you. It names the extension and server, which
 * support needs, and is built only from fields that never hold a password.
 */
export function buildReport(input: {
  generatedAt: Date;
  build: string;
  online: boolean;
  microphone: string;
  speaker: string;
  accounts: DiagnosticsAccount[];
  statuses: RegistrationStatus[];
}): string {
  const onOff = (v: boolean) => (v ? "on" : "off");
  return [
    "YeyoFone diagnostics",
    "Contains your extension and server address, no passwords.",
    `Generated: ${input.generatedAt.toISOString()}`,
    `App: macOS desktop, ${input.build}`,
    `Network: ${input.online ? "online" : "offline"}`,
    `Microphone: ${input.microphone}`,
    `Speaker: ${input.speaker}`,
    `Accounts: ${input.accounts.length}`,
    ...input.accounts.map((a) => {
      const d = diagnose(
        a.enabled,
        input.online,
        input.statuses.find((s) => s.accountId === a.id),
      );
      const sip = d.sipCode === null ? "" : ` (SIP ${d.sipCode})`;
      return [
        `- ${a.username}@${a.host}`,
        `${a.transport.toUpperCase()} port ${a.port}`,
        `srtp ${a.requireSrtp ? "required" : "optional"}`,
        `ice ${onOff(a.ice)}`,
        `stun ${onOff(!!a.stunServer)}`,
        `turn ${onOff(!!a.turnServer)}`,
        a.enabled ? "enabled" : "disabled",
        `registration: ${d.code}${sip}`,
      ].join(" | ");
    }),
  ].join("\n");
}
