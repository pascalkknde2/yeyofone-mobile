// Stand-ins for testing video meetings: a LiveKit server in Docker with its well-known
// development key, and the one PBX add-on action the web app uses. Never expose either.
import { createHmac } from "node:crypto";

/** The only API key the stand-in add-on accepts. */
export const KEY = "dev-api-key-for-local-tests-only-0000";
const CONTAINER = "yeyofone-e2e-livekit";

const encode = (value: object) => Buffer.from(JSON.stringify(value)).toString("base64url");

function token(room: string, identity: string) {
  const now = Math.floor(Date.now() / 1000);
  const body = `${encode({ alg: "HS256", typ: "JWT" })}.${encode({
    iss: "devkey",
    sub: identity,
    name: `dev ${identity.slice(0, 4)} · 1000`,
    nbf: now - 30,
    exp: now + 600,
    video: { roomJoin: true, room, canPublish: true, canSubscribe: true, canPublishData: true },
  })}`;
  return `${body}.${createHmac("sha256", "secret").update(body).digest("base64url")}`;
}

export function servePbx(port = 5091) {
  return Bun.serve({
    hostname: "127.0.0.1",
    port,
    async fetch(request) {
      const form = new URLSearchParams(await request.text());
      // FusionPBX sends a wrong key to its login page.
      if (form.get("key") !== KEY) return new Response(null, { status: 302, headers: { Location: "/login.php" } });
      const room = form.get("room") ?? "";
      return Response.json({ version: 1, data: { url: "ws://localhost:7880", token: token(room, form.get("device") ?? "") } });
    },
  });
}

const docker = async (...args: string[]) => {
  try {
    return (await Bun.spawn(["docker", ...args], { stdout: "ignore", stderr: "ignore" }).exited) === 0;
  } catch {
    return false;
  }
};

export async function startLiveKit() {
  const started = await docker(
    "run", "--rm", "-d", "--name", CONTAINER,
    "-p", "127.0.0.1:7880:7880", "-p", "127.0.0.1:7881:7881", "-p", "127.0.0.1:7882:7882/udp",
    "livekit/livekit-server", "--dev", "--bind", "0.0.0.0", "--node-ip", "127.0.0.1",
  );
  if (!started) return false;
  for (let i = 0; i < 100; i++) {
    if (await fetch("http://127.0.0.1:7880").then((r) => r.ok, () => false)) return true;
    await Bun.sleep(200);
  }
  return false;
}

export const stopLiveKit = () => docker("stop", CONTAINER);
