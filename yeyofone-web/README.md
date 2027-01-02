# YeyoFone web

The YeyoFone phone in a browser: calls (mute, hold, keypad, transfer), history,
contacts, text chat,
voicemail, do not disturb, notifications, a choice of microphone and speaker, and video meetings. Next.js, TypeScript, Tailwind CSS and SIP.js. Calls and
messages go straight from the browser to the phone system over a secure WebSocket.
This app's server serves the pages and forwards one request: the video meeting pass.

## Develop

```sh
bun install
bun run sip:dev     # local stand-in phone server on ws://localhost:5090
bun run dev         # http://localhost:3000
```

On the sign-in page open **Server settings** and use `ws://localhost:5090` with domain
`localhost`. Sign in as two extensions in two windows to call between them.

`bun run test:e2e` builds the app and runs the whole flow in headless Chrome.
`bun run typecheck && bun run lint` check the code.

## Deploy to a VPS

Copy `.env.example` to `.env.production` and set the values **before building**.
The page must be served over HTTPS, or the browser will not give it the microphone.

With Docker:

```sh
docker build -t yeyofone-web .
docker run -d --restart unless-stopped -p 127.0.0.1:3000:3000 --name yeyofone-web yeyofone-web
```

Pass `--build-arg NEXT_PUBLIC_SIP_WSS_URL=...` to `docker build` to change the server.

Without Docker (Node 24):

```sh
bun install && bun run build
cp -r public .next/standalone/ && cp -r .next/static .next/standalone/.next/
HOSTNAME=127.0.0.1 PORT=3000 node .next/standalone/server.js
```

Then put a web server with a certificate in front of port 3000, for example Caddy:

```
phone.example.com {
    reverse_proxy 127.0.0.1:3000
}
```

## Video meetings

The same rooms as the other YeyoFone apps (see `../MEETINGS.md`): audio, camera, screen
sharing, chat and raised hands, through LiveKit on the phone system. Each person enters their
own FusionPBX API key; it stays in the page's memory only.

The browser cannot call the PBX add-on from another site, so `/api/meeting-pass` forwards the
key to the address in `PBX_API_URL` (default `https://sysinfos.co.uk/app/yeyofone/api.php`),
which is read when the server starts. The key passes through this server but is not stored or
logged, so run it only on a server you trust, over HTTPS.

`bun run test:e2e` tries meetings too when Docker is running, with a local LiveKit server.

## What the phone system needs

The PBX must accept SIP over a secure WebSocket (`wss://`) with a certificate browsers
trust, and WebRTC audio (DTLS-SRTP). FreeSWITCH does this with a `wss-binding` on a SIP
profile; the port must be open in the firewall.

## Where data is kept

Settings, history, contacts and messages stay in this browser. The password is never saved, so a
reload asks for it again. Messages sent while the browser is closed do not arrive later.
