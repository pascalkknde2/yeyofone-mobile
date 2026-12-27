import { expect, test } from "bun:test";
import {
  MAX_PER_PEER,
  addMessage,
  parseLog,
  peerKey,
  sendableBody,
  type ChatMessage,
} from "../src/chatLog";
import { createChatStore, type TextEvent } from "../src/chatStore";

function setup(failSend = false) {
  const saved = new Map<string, string>();
  const sent: string[][] = [];
  const store = createChatStore(
    {
      getItem: (key) => saved.get(key) ?? null,
      setItem: (key, value) => void saved.set(key, value),
    },
    async (...args) => {
      sent.push(args);
      if (failSend) throw new Error("offline");
    },
  );
  const event = (over: Partial<TextEvent>): TextEvent => ({
    accountId: "a",
    kind: 1,
    code: 0,
    user: "1006",
    body: "hi",
    ...over,
  });
  const status = () => store.getState().messages[0]!.status;
  return { store, sent, saved, event, status };
}

test("a sent text is delivered only once the other app confirms it", () => {
  const { store, event, status } = setup();
  store.send("a", "1006", "hi");
  expect(status()).toBe("sending");
  store.receive(event({ kind: 3, code: 202 }));
  expect(status()).toBe("sent");
  store.receive(event({ kind: 2 }));
  expect(status()).toBe("delivered");
});

test("a refused or unsendable text is not delivered and can be retried", async () => {
  const refused = setup();
  refused.store.send("a", "1006", "hi");
  refused.store.receive(refused.event({ kind: 3, code: 404 }));
  expect(refused.status()).toBe("failed");
  refused.store.retry(refused.store.getState().messages[0]!.id, "a");
  expect(refused.status()).toBe("sending");
  expect(refused.sent.length).toBe(2);
  refused.store.remove(refused.store.getState().messages[0]!.id);

  const offline = setup(true);
  offline.store.send("a", "1006", "hi");
  await Promise.resolve();
  await Promise.resolve();
  expect(offline.status()).toBe("failed");
});

test("a received text is stored, confirmed and unread until opened", () => {
  const { store, sent, saved, event } = setup();
  store.receive(event({}));
  expect(sent).toEqual([["text_receipt", "a", "1006", "hi"]]);
  expect(store.getState().unread["1006"]).toBe(1);
  expect(saved.get("yeyofone.chat")).toContain('"hi"');
  store.open("1006");
  expect(store.getState().unread["1006"]).toBeUndefined();
  store.receive(event({}));
  expect(store.getState().unread["1006"]).toBeUndefined();
});

test("history loads safely and stays bounded", () => {
  const message: ChatMessage = {
    id: "1",
    peer: "1006",
    accountId: "a",
    body: "hi",
    at: 1,
    outgoing: true,
    status: "sending",
  };
  expect(parseLog(JSON.stringify([message]))[0]!.status).toBe("failed");
  expect(parseLog("not json")).toEqual([]);
  let log: ChatMessage[] = [];
  for (let i = 0; i <= MAX_PER_PEER; i++)
    log = addMessage(log, { ...message, id: String(i) });
  expect(log.length).toBe(MAX_PER_PEER);
  expect(log[0]!.id).toBe("1");
});

test("only extensions and non-empty texts can be sent", () => {
  expect(peerKey(" 1006 ")).toBe("1006");
  expect(peerKey("sip:x@y")).toBeNull();
  expect(sendableBody("   ")).toBeNull();
  expect(sendableBody(" hi ")).toBe("hi");
  expect(sendableBody("é".repeat(2000))).toBe("é".repeat(2000));
  expect(sendableBody("€".repeat(2000))).toBeNull();
});
