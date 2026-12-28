/** Fixed when the app is built (NEXT_PUBLIC_ values are inlined into the bundle). */
export const defaults = {
  server: process.env.NEXT_PUBLIC_SIP_WSS_URL ?? "wss://sysinfos.co.uk:7443/sip",
  domain: process.env.NEXT_PUBLIC_SIP_DOMAIN ?? "sysinfos.co.uk",
};

/** STUN lets the browser learn its public address; the PBX needs it for audio. */
export const stunUrl = process.env.NEXT_PUBLIC_STUN_URL ?? "stun:stun.l.google.com:19302";
