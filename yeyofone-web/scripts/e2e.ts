/* eslint-disable @typescript-eslint/no-explicit-any -- raw DevTools protocol messages */
// Two real browsers sign in to the local test server, call and message each other.
// Needs a built app (`bun run build`) and Google Chrome. Run: bun run test:e2e
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { seen, serve } from "./dev-sip-server";
import { KEY, startLiveKit, stopLiveKit, servePbx } from "./dev-meeting-server";

const CHROME = process.env.CHROME ?? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const SHOTS = process.env.SHOTS;
const APP = "http://localhost:3100";

const sip = serve(5090);
const pbx = servePbx(5091);
const meetings = await startLiveKit();
const app = Bun.spawn(["bunx", "next", "start", "-p", "3100"], {
  stdout: "ignore",
  stderr: "ignore",
  env: { ...process.env, PBX_API_URL: "http://127.0.0.1:5091/app/yeyofone/api.php" },
});
const profile = mkdtempSync(join(tmpdir(), "yeyofone-e2e-"));
const chrome = Bun.spawn(
  [CHROME, "--headless=new", "--remote-debugging-port=9333", `--user-data-dir=${profile}`, "--use-fake-device-for-media-stream", "--use-fake-ui-for-media-stream", "--autoplay-policy=no-user-gesture-required", "--no-first-run", "about:blank"],
  { stdout: "ignore", stderr: "ignore" },
);

async function until<T>(what: string, check: () => Promise<T> | T, ms = 20000): Promise<T> {
  const end = Date.now() + ms;
  for (;;) {
    try {
      const value = await check();
      if (value) return value;
    } catch {}
    if (Date.now() > end) throw new Error(`Timed out waiting for ${what}`);
    await Bun.sleep(150);
  }
}

// A string written into the code that runs in the page.
const literal = (value: string) =>
  JSON.stringify(value).replace(/[<>/\u2028\u2029]/g, (c) => `\\u${c.charCodeAt(0).toString(16).padStart(4, "0")}`);

let failed = false;
try {
  await until("the app", async () => (await fetch(APP)).ok);
  const version = await until("Chrome", async () => (await fetch("http://127.0.0.1:9333/json/version")).json());
  const socket = new WebSocket((version as { webSocketDebuggerUrl: string }).webSocketDebuggerUrl);
  await new Promise((resolve) => (socket.onopen = resolve));
  let next = 0;
  const pending = new Map<number, (m: any) => void>();
  socket.onmessage = (event) => {
    const message = JSON.parse(String(event.data));
    const reply = pending.get(message.id);
    if (typeof reply === "function") reply(message);
  };
  const send = (method: string, params: object = {}, sessionId?: string) =>
    new Promise<any>((resolve, reject) => {
      const id = ++next;
      pending.set(id, (m) => (m.error ? reject(new Error(m.error.message)) : resolve(m.result)));
      socket.send(JSON.stringify({ id, method, params, sessionId }));
    });

  async function open(width: number, height: number) {
    const { browserContextId } = await send("Target.createBrowserContext");
    const { targetId } = await send("Target.createTarget", { url: "about:blank", browserContextId });
    const { sessionId } = await send("Target.attachToTarget", { targetId, flatten: true });
    await send("Page.enable", {}, sessionId);
    await send("Emulation.setDeviceMetricsOverride", { width, height, deviceScaleFactor: 1, mobile: false }, sessionId);
    // Keep the peer connections so the test can see that audio really arrives.
    await send("Page.addScriptToEvaluateOnNewDocument", { source: `window.pcs=[];const P=RTCPeerConnection;window.RTCPeerConnection=class extends P{constructor(c){super(c);pcs.push(this)}}` }, sessionId);
    await send("Page.navigate", { url: APP }, sessionId);
    const run = async (expression: string) => {
      const result = await send("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true }, sessionId);
      if (result.exceptionDetails) throw new Error(result.exceptionDetails.exception?.description);
      return result.result.value;
    };
    const text = () => run("document.body.innerText") as Promise<string>;
    return {
      run,
      text,
      sees: (words: string) => until(`“${words}”`, async () => (await text()).includes(words)),
      click: (label: string) =>
        until(`button ${label}`, () => run(`(()=>{const b=[...document.querySelectorAll('button')].find(b=>(b.getAttribute('aria-label')||b.innerText.trim())===${literal(label)}&&!b.disabled);b?.click();return !!b})()`)),
      fill: (selector: string, value: string) =>
        until(`field ${selector}`, () => run(`(()=>{const i=document.querySelector(${literal(selector)});if(!i)return false;Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(i,${literal(value)});i.dispatchEvent(new Event('input',{bubbles:true}));return true})()`)),
      shot: async (name: string) => {
        if (!SHOTS) return;
        const { data } = await send("Page.captureScreenshot", {}, sessionId);
        writeFileSync(join(SHOTS, `${name}.png`), Buffer.from(data, "base64"));
      },
    };
  }

  const alice = await open(1100, 800);
  const bob = await open(390, 780);
  async function signIn(page: typeof alice, extension: string) {
    // The form is in the server's HTML before React listens to it.
    await until("the page to be ready", () => page.run(`Object.keys(document.querySelector('form')||{}).some(k=>k.startsWith('__react'))`));
    await page.fill('input[autocomplete="username"]', extension);
    await page.fill('input[type="password"]', "test");
    await page.run(`document.querySelector('details').open=true`);
    await page.run(`(()=>{const set=(i,v)=>{Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set.call(i,v);i.dispatchEvent(new Event('input',{bubbles:true}))};const f=document.querySelectorAll('details input');set(f[0],'ws://localhost:5090');set(f[1],'localhost')})()`);
    await page.click("Sign in");
  }
  const step = (name: string) => console.log(`ok  ${name}`);

  await alice.sees("Sign in");
  await alice.shot("1-sign-in");
  await signIn(alice, "999");
  await alice.sees("was not accepted");
  await alice.click("Settings");
  await alice.click("My settings");
  await alice.click("Sign out");
  step("a refused sign-in is explained");

  await signIn(alice, "1001");
  await signIn(bob, "1002");
  await alice.sees("1001 · Ready");
  await bob.sees("1002 · Ready");
  step("both extensions sign in");

  await alice.fill('input[aria-label="Number to call"]', "1002");
  await alice.click("Call");
  await bob.sees("Incoming call");
  await bob.shot("2-incoming-phone");
  await bob.click("Answer");
  await alice.sees("Mute");
  await bob.sees("Mute");
  step("a call rings and is answered");

  const received = `(async()=>{let n=0;for(const pc of pcs){(await pc.getStats()).forEach(s=>{if(s.type==='inbound-rtp'&&s.kind==='audio')n+=s.packetsReceived})}return n})()`;
  await until("audio at both ends", async () => (await alice.run(received)) > 20 && (await bob.run(received)) > 20);
  step("audio arrives in both directions");

  await alice.click("Mute");
  await alice.sees("Unmute");
  await alice.click("Unmute");
  await alice.click("Hold");
  await alice.sees("On hold");
  await alice.shot("3-on-hold");
  await alice.click("Resume");
  await alice.sees("Mute");
  step("mute, hold and resume");

  await alice.click("Keypad");
  await alice.click("5");
  await until("the keypad tone", () => seen.some((line) => line.startsWith("INFO ")) || alice.run(`pcs.some(p=>p.getSenders().some(s=>s.dtmf))`));
  await alice.click("Transfer");
  await alice.fill('input[aria-label="Transfer to"]', "1003");
  await alice.run(`document.querySelector('input[aria-label="Transfer to"]').form.requestSubmit()`);
  await until("the transfer request", () => seen.some((line) => line.startsWith("REFER ")));
  await until("both sides to clear", async () => !(await alice.text()).includes("Hang up") && !(await bob.text()).includes("Hang up"));
  step("keypad and transfer");

  await alice.click("Recents");
  await alice.sees("1002");
  await alice.shot("4-recents");
  await bob.shot("4-recents-phone");
  await bob.click("Recents");
  await bob.sees("1001");
  step("the call is in both histories");

  await alice.click("Dialer");
  await alice.fill('input[aria-label="Number to call"]', "1002");
  await alice.click("Call");
  await bob.sees("Incoming call");
  await alice.click("Hang up");
  await until("the cancelled call to clear", async () => !(await bob.text()).includes("Incoming call"));
  await bob.sees("Missed call");
  step("a call given up before answer shows as missed");

  await alice.click("Contacts");
  await alice.fill('input[aria-label="Name"]', "Bob");
  await alice.fill('input[aria-label="Number"]', "1002");
  await alice.click("Save");
  await alice.click("Chat");
  await alice.fill('input[aria-label="Message"]', "Hello from the browser");
  await alice.click("Send");
  await alice.sees("Delivered");
  await bob.click("Message, 1 new");
  await bob.click("1001");
  await bob.sees("Hello from the browser");
  await alice.shot("5-chat");
  await alice.click("Monitor");
  await alice.sees("Recent missed calls");
  await alice.sees("Calls today");
  await alice.shot("7-monitor");
  await alice.click("Analytics");
  await alice.sees("Calls per day");
  await alice.click("30 days");
  await alice.sees("Talk time");
  await alice.shot("8-analytics");
  await bob.click("Analytics");
  await bob.sees("Calls by hour of day");
  await bob.shot("8-analytics-phone");
  step("monitor and analytics count the calls");
  await alice.click("Settings");
  await alice.sees("Global settings");
  await alice.shot("6-settings");
  step("a saved contact, and a text with its delivery receipt");

  await bob.click("Inbox, 2 new");
  await bob.sees("New messages");
  await bob.shot("9-inbox-phone");
  await bob.click("Listen to voicemail");
  await until("the voicemail call", () => seen.some((line) => line.startsWith("INVITE sip:*97@")));
  step("waiting voicemail is counted and can be called");

  await bob.click("Do not disturb");
  await alice.click("Dialer");
  await alice.fill('input[aria-label="Number to call"]', "1002");
  await alice.click("Call");
  await until("the refused call to clear", async () => !(await alice.text()).includes("Hang up"));
  if ((await bob.text()).includes("Incoming call")) throw new Error("Rang despite do not disturb");
  await bob.click("Recents, 1 new");
  await bob.sees("Missed call");
  await bob.click("Do not disturb");
  step("do not disturb turns calls away and records them");

  await alice.click("Settings");
  await alice.click("My settings");
  await alice.click("Find my microphones and speakers");
  await until("a microphone to choose", () => alice.run(`document.querySelector('select').options.length>1`));
  await alice.run(`(()=>{const s=document.querySelector('select');Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype,'value').set.call(s,s.options[1].value);s.dispatchEvent(new Event('change',{bubbles:true}))})()`);
  await until("the choice to be kept", () => alice.run(`!!localStorage.getItem('yeyofone:mic')`));
  await alice.shot("10-my-settings");
  await alice.click("Dialer");
  await alice.fill('input[aria-label="Number to call"]', "1002");
  await alice.click("Call");
  await bob.sees("Incoming call");
  await bob.click("Answer");
  await until("audio from the chosen microphone", async () => (await alice.run(received)) > 20 && (await bob.run(received)) > 20);
  await alice.click("Hang up");
  await until("the call to clear", async () => !(await alice.text()).includes("Hang up"));
  step("a chosen microphone is used");

  if (!meetings) console.log("--  video meetings skipped: Docker is not running");
  else {
    await alice.click("Meet");
    await alice.fill('input[aria-label="Room"]', "Team");
    await alice.fill('input[aria-label="Your name"]', "Alice");
    await alice.fill('input[aria-label="API key"]', "x".repeat(40));
    await alice.click("Join meeting");
    await alice.sees("didn’t accept the API key");
    await alice.fill('input[aria-label="API key"]', KEY);
    await alice.click("Join meeting");
    await alice.sees("Room: team");
    await bob.click("Meet");
    await bob.fill('input[aria-label="Room"]', "https://localhost/app/yeyofone/meet.php?room=team");
    await bob.fill('input[aria-label="API key"]', KEY);
    await bob.run(`[...document.querySelectorAll('input[type="checkbox"]')][1].click()`);
    await bob.click("Join meeting");
    await alice.sees("2 here");
    await bob.sees("Alice");
    step("two people join a meeting room, by name and by invitation link");

    const frames = `document.querySelector('ul[aria-label="People"] video')?.videoWidth>0`;
    await until("the camera at the other end", () => alice.run(frames));
    await until("meeting audio", async () => (await alice.run(received)) > 20);
    await bob.click("Raise hand");
    await alice.sees("Hand up");
    await alice.fill('input[aria-label="Meeting message"]', "Hello room");
    await alice.click("Send");
    await bob.sees("Hello room");
    await alice.shot("11-meeting");
    await bob.shot("11-meeting-phone");
    step("camera, sound, raised hand and chat reach the other person");

    await alice.click("Dialer");
    await alice.sees("You’re in the meeting");
    await alice.fill('input[aria-label="Number to call"]', "1002");
    await alice.click("Call");
    await bob.sees("Incoming call");
    await alice.click("Meet");
    await alice.sees("off while you’re on a phone call");
    await alice.click("Hang up");
    await alice.click("Mic on");
    await alice.sees("Mic off");
    step("a phone call quietens the meeting, which carries on across pages");

    await bob.click("Leave");
    await alice.sees("1 here");
    await alice.click("Leave");
    await alice.sees("Join meeting");
    step("people leave the room");
  }

  await alice.run("location.reload()");
  await alice.sees("Sign in");
  await until("no password in browser storage", () => alice.run(`sessionStorage.length===0&&!JSON.stringify(localStorage).includes('password')`));
  step("a reload asks for the password again");
  console.log("All browser checks passed.");
} catch (error) {
  failed = true;
  console.error(error);
} finally {
  chrome.kill();
  app.kill();
  void sip.stop(true);
  void pbx.stop(true);
  await stopLiveKit();
  await chrome.exited;
  rmSync(profile, { recursive: true, force: true });
}
process.exit(failed ? 1 : 0);
