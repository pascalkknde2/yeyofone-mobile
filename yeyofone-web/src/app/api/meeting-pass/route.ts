// A browser may not call the PBX add-on from another site, so this forwards the one request a
// meeting needs. The address is fixed by the server, never taken from the page, and the API key
// is passed on without being stored or logged.

const ADD_ON = () => process.env.PBX_API_URL || "https://sysinfos.co.uk/app/yeyofone/api.php";

const refuse = (status: number, error: string) =>
  Response.json({ error }, { status, headers: { "Cache-Control": "no-store" } });

const REASONS: Record<string, [number, string]> = {
  permission: [403, "Your phone system user doesn’t have an extension, so it can’t join meetings."],
  meetings_not_set_up: [404, "Video meetings aren’t set up on your phone system."],
  invalid_room: [400, "Room names start with a letter or number and have up to 40 characters."],
  unknown_action: [502, "The phone system add-on is out of date."],
};

export async function POST(request: Request) {
  const body = (await request.json().catch(() => null)) as Record<string, unknown> | null;
  const text = (name: string) => (typeof body?.[name] === "string" ? (body[name] as string).trim() : "");
  const key = text("key");
  const room = text("room");
  const device = text("device");
  if (!/^[0-9A-Za-z_-]{31,128}$/.test(key)) return refuse(400, "That doesn’t look like an API key.");
  if (!/^[\p{L}\p{N}][\p{L}\p{N} _-]{0,39}$/u.test(room)) return refuse(...REASONS.invalid_room);
  if (!/^[0-9A-Za-z-]{8,64}$/.test(device)) return refuse(400, "Reload the page and try again.");

  let response: Response;
  try {
    response = await fetch(ADD_ON(), {
      method: "POST",
      body: new URLSearchParams({ key, action: "meeting_token", room, device }),
      redirect: "manual",
      cache: "no-store",
      signal: AbortSignal.timeout(15000),
    });
  } catch {
    return refuse(502, "Couldn’t reach the phone system.");
  }
  // FusionPBX redirects to its login page when the key is wrong.
  const reply = (await response.json().catch(() => null)) as { version?: number; data?: Record<string, unknown> } | null;
  const data = reply?.version === 1 ? reply.data : null;
  if (response.ok && typeof data?.url === "string" && typeof data.token === "string") {
    return Response.json({ url: data.url, token: data.token }, { headers: { "Cache-Control": "no-store" } });
  }
  const known = typeof data?.error === "string" ? REASONS[data.error] : undefined;
  return known ? refuse(...known) : refuse(401, "The phone system didn’t accept the API key.");
}
