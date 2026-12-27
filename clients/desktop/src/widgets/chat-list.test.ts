import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  ChatRegistry,
  type Conversation,
  type ConversationEntry,
  type SessionSummary,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

class FakeConnection implements ChatConnection {
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
  readonly opened: string[] = [];
  loads = 0;
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: false,
  };
  private readonly listeners = new Set<(conversation: Conversation) => void>();

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  openChat(sessionId: string): boolean {
    this.opened.push(sessionId);
    return true;
  }
  loadOlder(): boolean {
    this.loads++;
    return true;
  }
  newChat(): boolean {
    return true;
  }
  send(): boolean {
    return true;
  }
  start(): void {}
  stop(): boolean {
    return true;
  }
  answer(): boolean {
    return true;
  }
  setMode(): boolean {
    return true;
  }
  setNewChatMode(): boolean {
    return true;
  }
  giveTrust(): boolean {
    return true;
  }
  askAgain(): boolean {
    return true;
  }
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of this.listeners) listener(this.conversation);
  }
}

const chat = (id: string, hour: number, more: Partial<SessionSummary> = {}): SessionSummary => ({
  session_id: id,
  title: `Chat ${id}`,
  created_at: `2026-12-19T0${hour}:00:00Z`,
  last_turn_at: `2026-12-19T0${hour}:30:00Z`,
  state: "idle",
  mode_id: "ask",
  pinned: false,
  archived: false,
  ...more,
});

let root: HTMLElement;
let connection: FakeConnection;

beforeEach(() => {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  mountPage(root, BUILTIN_LAYOUT, { connection, reload: () => {} });
});
afterEach(() => root.remove());

function role<T extends HTMLElement = HTMLElement>(name: string, within: Element = root): T {
  const element = within.querySelector<T>(`[data-role="${name}"]`);
  if (!element) throw new Error(`No ${name}`);
  return element;
}
const choices = () => [
  ...root.querySelectorAll<HTMLButtonElement>('[data-role="chat-list"] > li > button'),
];
const titles = () => choices().map((choice) => role("chat-title", choice).textContent);

describe("the list of chats", () => {
  it("UIPKG-9: stands between the header and the conversation, in a slot of its own", () => {
    const slots = [...root.querySelectorAll<HTMLElement>("[data-slot]")];
    expect(slots.map((slot) => slot.dataset["slot"])).toEqual(["head", "side", "main", "foot"]);
    expect(slots[1]?.querySelector("cd-chat-list")).not.toBeNull();
  });

  it("UI-20: shows each chat with its title as text, the time of its last turn and a mark of its state", () => {
    expect(role("chats-none").hidden).toBe(false);
    connection.chats.update(chat("a", 1, { title: "<b>bold</b>", state: "waiting" }));
    connection.chats.update(chat("b", 2, { state: "answering" }));
    connection.chats.update(chat("c", 3, { state: "interrupted" }));
    connection.chats.update(chat("d", 4));

    expect(role("chats-none").hidden).toBe(true);
    expect(titles()).toEqual(["<b>bold</b>", "Chat d", "Chat c", "Chat b"]);
    expect(root.querySelector("b")).toBeNull();
    expect(choices().map((choice) => choice.dataset["chatState"])).toEqual([
      "waiting",
      "idle",
      "interrupted",
      "answering",
    ]);
    expect(
      choices().map((choice) => choice.querySelector('[data-role="chat-mark"]')?.textContent),
    ).toEqual(["Waiting for you", undefined, "Interrupted", "Answering…"]);
    const time = choices()[0]?.querySelector("time");
    expect(time?.dateTime).toBe("2026-12-19T01:30:00Z");
    expect(time?.textContent).not.toBe("");
  });

  it("UI-21: sorts as the owner chooses, and the switch puts waiting chats first or not", () => {
    connection.chats.update(chat("b", 1, { state: "waiting" }));
    connection.chats.update(chat("a", 2));
    expect(role<HTMLInputElement>("waiting-first").checked).toBe(true);
    expect(titles()).toEqual(["Chat b", "Chat a"]);

    role("waiting-first").click();
    expect(titles()).toEqual(["Chat a", "Chat b"]);

    const sort = role<HTMLSelectElement>("chat-sort");
    expect(sort.value).toBe("last_turn");
    connection.chats.update(chat("c", 3, { created_at: "2026-12-18T00:00:00Z" }));
    sort.value = "created";
    sort.dispatchEvent(new Event("change"));
    expect(titles()).toEqual(["Chat a", "Chat b", "Chat c"]);
    sort.value = "title";
    sort.dispatchEvent(new Event("change"));
    connection.chats.update(chat("0", 1));
    expect(titles()).toEqual(["Chat 0", "Chat a", "Chat b", "Chat c"]);
  });

  it("UI-22: a click shows the chat, and the one that is shown is marked", () => {
    connection.chats.update(chat("a", 1));
    connection.chats.update(chat("b", 2));
    choices()[1]?.click();
    expect(connection.opened).toEqual(["a"]);

    const current = () => choices().map((choice) => choice.getAttribute("aria-current"));
    expect(current()).toEqual([null, null]);
    connection.chats.show("a");
    expect(current()).toEqual([null, "true"]);
    connection.chats.show(undefined);
    expect(current()).toEqual([null, null]);
  });

  it("keeps the focus on a chat that changes its place, and forgets one that is gone", () => {
    connection.chats.update(chat("a", 1));
    connection.chats.update(chat("b", 2));
    const choice = choices()[1];
    choice?.focus();

    connection.chats.update(chat("a", 3, { title: "Renamed" }));

    expect(titles()).toEqual(["Renamed", "Chat b"]);
    expect(choices()[0]).toBe(choice);
    expect(document.activeElement).toBe(choice);

    connection.chats.read();
    connection.chats.page({ type: "session.list.page", sessions: [], next_cursor: null });
    expect(choices()).toEqual([]);
    expect(role("chats-none").hidden).toBe(false);
  });

  it("UI-5: no chat can be chosen without a connection; the pairing screen has no list", () => {
    connection.chats.update(chat("a", 1));
    connection.change({ state: "lost" });
    connection.chats.update(chat("b", 2));
    expect(choices().map((choice) => choice.disabled)).toEqual([true, true]);
    expect(role("chats").hidden).toBe(false);

    connection.change({ state: "revoked" });
    expect(role("chats").hidden).toBe(true);
    connection.change({ state: "connected" });
    expect(role("chats").hidden).toBe(false);
    expect(choices().map((choice) => choice.disabled)).toEqual([false, false]);
  });
});

describe("the place in the conversation", () => {
  const user = (text: string): ConversationEntry => ({ kind: "user", text });
  const request = (state: "open" | "closed"): ConversationEntry => ({
    kind: "agent",
    id: "m1",
    text: "",
    complete: false,
    items: [
      {
        kind: "request",
        requestId: "r1",
        toolKind: "execute",
        title: "Run",
        details: "",
        options: [{ id: "allow", label: "Allow", kind: "allow_once" }],
        state,
      },
    ],
  });
  let seen: Element[];
  let main: HTMLElement;
  let height: number;

  beforeEach(() => {
    seen = [];
    height = 1000;
    main = root.querySelector<HTMLElement>('[data-slot="main"]') as HTMLElement;
    // jsdom has no layout: the slot scrolls, and is as high as the test says.
    main.setAttribute("style", "overflow-y: auto");
    Object.defineProperty(main, "scrollHeight", { get: () => height, configurable: true });
    Element.prototype.scrollIntoView = function (this: Element): void {
      seen.push(this);
    };
  });
  afterEach(() => {
    delete (Element.prototype as Partial<Element>).scrollIntoView;
  });

  it("UI-22: a chat that is chosen begins with its end, or with its open request", () => {
    connection.change({ entries: [user("one")] });

    connection.change({ visit: 1, entries: [] });
    main.scrollTop = 0;
    connection.change({ entries: [user("two"), request("closed")] });
    expect(main.scrollTop).toBe(1000);
    expect(seen).toEqual([]);

    connection.change({ visit: 2, entries: [] });
    main.scrollTop = 0;
    connection.change({ entries: [user("three"), request("open")] });
    expect(seen).toEqual([root.querySelector('[data-role="request"]')]);
    expect(main.scrollTop).toBe(0);

    // After that the owner decides what they see.
    connection.change({ entries: [user("three"), request("open"), user("four")] });
    expect(seen).toHaveLength(1);
    expect(main.scrollTop).toBe(0);
  });

  it("UI-25: earlier messages come above without moving what is seen", () => {
    const older = role<HTMLButtonElement>("older");
    expect(older.hidden).toBe(true);
    connection.change({ entries: [user("3")], hasOlder: true });
    expect(older.hidden).toBe(false);
    older.click();
    expect(connection.loads).toBe(1);

    main.scrollTop = 40;
    const before = root.querySelector('[data-role="messages"]');
    Object.defineProperty(main, "scrollHeight", {
      // Higher once the others are there.
      get: () => 1000 + 500 * ((before?.childElementCount ?? 1) - 1),
    });
    connection.change({ entries: [user("1"), user("2"), user("3")], hasOlder: true });
    expect(main.scrollTop).toBe(1040);

    // What comes below changes nothing.
    const below = { kind: "notice", notice: "no_client" } as const;
    connection.change({ entries: [user("1"), user("2"), user("3"), below], hasOlder: true });
    expect(main.scrollTop).toBe(1040);
  });
});

describe("earlier messages in sight", () => {
  it("UI-25: are asked for, again when the page that came leaves the button in sight", () => {
    const observers: Array<{ tell: (inSight: boolean) => void; watched: Element[] }> = [];
    class FakeObserver {
      watched: Element[] = [];
      constructor(callback: (entries: Array<{ isIntersecting: boolean }>) => void) {
        observers.push({
          tell: (isIntersecting) => callback([{ isIntersecting }]),
          watched: this.watched,
        });
      }
      observe(element: Element): void {
        this.watched.push(element);
      }
      unobserve(element: Element): void {
        const index = this.watched.indexOf(element);
        if (index >= 0) this.watched.splice(index, 1);
      }
    }
    Object.assign(window, { IntersectionObserver: FakeObserver });
    try {
      mountPage(root, BUILTIN_LAYOUT, { connection, reload: () => {} });
      // The others watch the end of what scrolls on its own (STYLE-7).
      const observer = observers.find(({ watched }) => watched.length === 0);
      expect(observer?.watched).toEqual([]);
      connection.change({ entries: [{ kind: "user", text: "2" }], hasOlder: true });
      expect(observer?.watched).toEqual([role("older")]);

      observer?.tell(false);
      expect(connection.loads).toBe(0);
      observer?.tell(true);
      expect(connection.loads).toBe(1);

      connection.change({
        entries: [
          { kind: "user", text: "1" },
          { kind: "user", text: "2" },
        ],
      });
      expect(observer?.watched).toEqual([role("older")]);
      const { hasOlder, ...whole } = connection.conversation;
      expect(hasOlder).toBe(true);
      connection.conversation = whole;
      connection.change({});
      expect(observer?.watched).toEqual([]);
      expect(role("older").hidden).toBe(true);
    } finally {
      delete (window as Partial<Window & typeof globalThis>).IntersectionObserver;
    }
  });
});
