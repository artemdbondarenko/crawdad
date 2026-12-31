import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type SessionSummary,
} from "@crawdad/shared";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const yes = (): boolean => true;

/** Plays the connection: the page only listens to it here, and asks it for a chat. */
class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  readonly opened: string[] = [];
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [{ kind: "user", text: "hello" }],
    canSend: true,
    canStop: false,
    fromStart: true,
  };
  private readonly listeners = new Set<(conversation: Conversation) => void>();
  readonly start = (): void => {};
  readonly answerPairing = yes;
  readonly send = yes;
  readonly stop = yes;
  readonly answer = yes;
  readonly setMode = yes;
  readonly setNewChatMode = yes;
  readonly giveTrust = yes;
  readonly askAgain = yes;
  readonly renameChat = yes;
  readonly pinChat = yes;
  readonly archiveChat = yes;
  readonly deleteChat = yes;
  readonly newChat = yes;
  readonly loadOlder = yes;
  readonly openChat = (sessionId: string): boolean => {
    this.opened.push(sessionId);
    return true;
  };

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of this.listeners) listener(this.conversation);
  }
  /** As when the timeline goes on above the first entry. */
  notFromStart(): void {
    const rest = { ...this.conversation };
    delete rest.fromStart;
    this.conversation = rest;
    this.change({ hasOlder: true });
  }
}

const chat = (id: string, title: string, more: Partial<SessionSummary> = {}): SessionSummary => ({
  session_id: id,
  title,
  created_at: "2026-12-20T10:00:00Z",
  last_turn_at: "2026-12-20T10:00:00Z",
  state: "idle",
  mode_id: "ask",
  pinned: false,
  archived: false,
  can_fork: true,
  ...more,
});

let connection: FakeConnection;
let root: HTMLElement;
const line = (): HTMLElement => {
  const element = root.querySelector<HTMLElement>('[data-role="subchat-line"]');
  if (!element) throw new Error("No line");
  return element;
};
const mainChat = (): HTMLButtonElement => {
  const button = line().querySelector("button");
  if (!button) throw new Error("No main chat");
  return button;
};

beforeEach(() => {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  connection.chats.update(chat("a", "Fix the build"));
  connection.chats.update(chat("b", "Update", { main_session_id: "a", without_fork: false }));
  connection.chats.update(chat("c", "Read", { main_session_id: "a", without_fork: true }));
  connection.chats.show("b");
  mountPage(
    root,
    {
      format: 1,
      variants: [{ root: { region: "app", slots: [{ slot: "main", widgets: ["conversation"] }] } }],
    },
    { connection, buttonPauseMs: 300, reload: () => {} },
  );
});

describe("the line a subchat begins with", () => {
  it("UI-67: says whether the agent knows the main chat, and shows that chat", () => {
    expect(line().hidden).toBe(false);
    expect(line().textContent).toBe(
      'The agent remembers the chat "Fix the build" up to this point.',
    );
    expect(line().hasAttribute("data-without-fork")).toBe(false);
    mainChat().click();
    expect(connection.opened).toEqual(["a"]);

    connection.chats.show("c");
    connection.change({ visit: 1 });
    expect(line().textContent).toBe(
      'This is just a new chat: the agent does not know the chat "Fix the build".',
    );
    expect(line().hasAttribute("data-without-fork")).toBe(true);

    connection.chats.show("b");
    connection.change({ visit: 2 });
    expect(line().hasAttribute("data-without-fork")).toBe(false);
  });

  it("UI-67: is no entry of the timeline and stands above the first one", () => {
    const list = root.querySelector('[data-role="messages"]');
    expect(line().nextElementSibling).toBe(list);
    expect(list?.childElementCount).toBe(1);
  });

  it("UI-67: has the present title of the main chat, as text only", () => {
    const button = mainChat();
    button.focus();
    connection.chats.update(chat("a", "<b>Renamed</b>"));
    expect(line().textContent).toContain('"<b>Renamed</b>"');
    expect(mainChat()).toBe(button);
    expect(document.activeElement).toBe(button);
  });

  it("UI-67: is not there for another chat, nor before the timeline is here from its beginning", () => {
    connection.notFromStart();
    expect(line().hidden).toBe(true);
    connection.change({ fromStart: true });
    expect(line().hidden).toBe(false);
    connection.chats.show("a");
    connection.change({ visit: 1 });
    expect(line().hidden).toBe(true);
    connection.chats.show(undefined);
    connection.change({ visit: 2 });
    expect(line().hidden).toBe(true);
  });

  it("UI-67: comes when the list tells of the main chat after the timeline, and moves nothing in sight", () => {
    connection.chats.remove("a");
    expect(line().hidden).toBe(true);
    const scroller = document.documentElement;
    Object.defineProperty(scroller, "scrollHeight", {
      configurable: true,
      get: () => (line().hidden ? 1000 : 1040),
    });
    scroller.scrollTop = 300;
    connection.chats.update(chat("a", "Fix the build"));
    expect(line().hidden).toBe(false);
    expect(scroller.scrollTop).toBe(340);
    Reflect.deleteProperty(scroller, "scrollHeight");
  });

  it("UI-38: does not take the owner to the end when they have scrolled up a little", () => {
    const history = root.querySelector<HTMLElement>('[data-role="history"]') as HTMLElement;
    connection.chats.remove("a");
    let answer = 0;
    let top = 0;
    const height = (): number => 1500 + answer + (line().hidden ? 0 : 40);
    const scroller = document.documentElement;
    Object.defineProperty(scroller, "scrollHeight", { configurable: true, get: height });
    Object.defineProperty(scroller, "clientHeight", { configurable: true, get: () => 500 });
    Object.defineProperty(scroller, "scrollTop", {
      configurable: true,
      get: () => top,
      set: (value: number) => (top = Math.max(0, Math.min(value, height() - 500))),
    });
    try {
      connection.change({ visit: 1 });
      expect(top).toBe(1000);
      top = 975;
      connection.chats.update(chat("a", "Fix the build"));
      expect(top).toBe(1015);
      answer = 100;
      connection.change({ entries: [{ kind: "user", text: "hello" }] });
      expect(top).toBe(1015);
      expect(history.contains(line())).toBe(true);
    } finally {
      for (const name of ["scrollHeight", "clientHeight", "scrollTop"]) {
        Reflect.deleteProperty(scroller, name);
      }
    }
  });

  it("UI-39: holds back the buttons of a request that the line has moved", async () => {
    const request = {
      kind: "request" as const,
      requestId: "r1",
      toolKind: "execute" as const,
      title: "Run",
      details: "",
      options: [{ id: "allow", label: "Allow", kind: "allow_once" as const }],
      state: "open" as const,
    };
    connection.chats.remove("a");
    connection.change({
      entries: [{ kind: "agent", id: "m1", text: "", complete: false, items: [request] }],
    });
    const button = root.querySelector<HTMLButtonElement>('[data-role="request-options"] button');
    const held = (): boolean => button?.hasAttribute("data-held") ?? false;
    await vi.waitFor(() => expect(held()).toBe(true));
    await vi.waitFor(() => expect(held()).toBe(false));
    if (button) button.getBoundingClientRect = () => ({ top: 40, left: 0 }) as DOMRect;
    connection.chats.update(chat("a", "Fix the build"));
    await vi.waitFor(() => expect(held()).toBe(true));
  });

  it("UI-67: opens no chat without a connection and is not on the pairing screen", () => {
    connection.change({ state: "lost" });
    expect(mainChat().disabled).toBe(true);
    connection.change({ state: "unpaired" });
    expect(line().hidden).toBe(true);
  });
});
