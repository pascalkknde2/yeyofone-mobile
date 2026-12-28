// A tiny SIP-over-WebSocket stand-in for local development and tests. It accepts any
// sign-in (except extension 999, to show the failure) and passes calls and messages
// between the browsers connected to it. Never expose it: it checks no passwords.
import type { ServerWebSocket } from "bun";

type Socket = ServerWebSocket<undefined>;
const users = new Map<string, Socket>(); // extension or contact user -> socket
const branches = new Map<string, Socket>(); // our Via branch -> who sent the request
export const seen: string[] = [];

const header = (message: string, name: string) =>
  message.match(new RegExp(`^${name}\\s*:\\s*(.*)$`, "im"))?.[1]?.trim() ?? "";
const userOf = (value: string) => value.match(/sips?:([^@;>\s]+)@/)?.[1] ?? "";

function reply(request: string, status: string, extra: string[] = []) {
  const to = header(request, "To");
  const copy = [...request.matchAll(/^Via\s*:.*$/gim)].map((m) => m[0].trim());
  return [
    `SIP/2.0 ${status}`,
    ...copy,
    `From: ${header(request, "From")}`,
    `To: ${to}${to.includes("tag=") ? "" : ";tag=dev"}`,
    `Call-ID: ${header(request, "Call-ID")}`,
    `CSeq: ${header(request, "CSeq")}`,
    ...extra,
    "Content-Length: 0",
    "",
    "",
  ].join("\r\n");
}

function handle(socket: Socket, message: string) {
  if (!message.trim()) return;
  const first = message.slice(0, message.indexOf("\r\n"));
  if (first.startsWith("SIP/2.0")) {
    // A response: take our Via off and hand it back.
    const via = message.match(/^Via\s*:.*branch=(z9hG4bKdev[^;\r\n]*).*\r\n/im);
    if (via) branches.get(via[1])?.send(message.replace(via[0], ""));
    return;
  }
  const [method, uri] = first.split(" ");
  seen.push(first);
  const contact = userOf(header(message, "Contact"));
  if (contact) users.set(contact, socket);
  if (method === "REGISTER") {
    const extension = userOf(header(message, "To"));
    if (extension === "999") return void socket.send(reply(message, "403 Forbidden"));
    users.set(extension, socket);
    return void socket.send(
      reply(message, "200 OK", [`Contact: ${header(message, "Contact")}`, "Expires: 300"]),
    );
  }
  if (method === "REFER") {
    console.log("REFER to", header(message, "Refer-To"));
    return void socket.send(reply(message, "202 Accepted"));
  }
  if (method === "OPTIONS") return void socket.send(reply(message, "200 OK"));
  const target = users.get(userOf(uri));
  if (!target) {
    if (method !== "ACK") socket.send(reply(message, "480 Temporarily Unavailable"));
    return;
  }
  const incoming = message.match(/branch=([^;\r\n]+)/)?.[1] ?? "";
  const branch = `z9hG4bKdev${incoming.slice(7)}`;
  branches.set(branch, socket);
  target.send(message.replace("\r\n", `\r\nVia: SIP/2.0/WS dev.invalid;branch=${branch}\r\n`));
}

export function serve(port = 5090) {
  return Bun.serve<undefined>({
    hostname: "127.0.0.1",
    port,
    fetch(request, server) {
      return server.upgrade(request, { headers: { "Sec-WebSocket-Protocol": "sip" } })
        ? undefined
        : new Response("SIP over WebSocket only", { status: 426 });
    },
    websocket: {
      message: (socket, data) => handle(socket, String(data)),
      close(socket) {
        for (const [user, other] of users) if (other === socket) users.delete(user);
      },
    },
  });
}

if (import.meta.main) {
  serve();
  console.log("Local SIP test server on ws://localhost:5090 (use domain localhost)");
}
