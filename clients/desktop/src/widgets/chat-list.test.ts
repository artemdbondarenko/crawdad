import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type ConversationEntry,
  type SessionSummary,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  readonly opened: string[] = [];
  readonly asked: Array<[string, string, string | boolean]> = [];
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
  renameChat(sessionId: string, title: string): boolean {
    if (this.conversation.state !== "connected") return false;
    this.asked.push(["rename", sessionId, title]);
    return true;
  }
  pinChat(sessionId: string, pinned: boolean): boolean {
    this.asked.push(["pin", sessionId, pinned]);
    return true;
  }
  archiveChat(sessionId: string, archived: boolean): boolean {
    this.asked.push(["archive", sessionId, archived]);
    return true;
  }
  deleteChat({ session_id, state, last_turn_at }: SessionSummary): boolean {
    this.asked.push(["delete", session_id, `${state} ${last_turn_at}`]);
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
  can_fork: false,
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
const choices = () => [...root.querySelectorAll<HTMLButtonElement>('[data-role="chat-choice"]')];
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

  it("SES-6, UI-20: a chat without a title is called Picture", () => {
    connection.chats.update(chat("a", 1, { title: "" }));
    expect(titles()).toEqual(["Picture"]);
    expect(role("chat-title").lang).toBe("en");
    expect(role("chat-more").getAttribute("aria-label")).toBe("Actions for the chat Picture");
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

describe("the menu of a chat", () => {
  const PAUSE = 500;
  const row = (id: string) => {
    const found = [...root.querySelectorAll<HTMLElement>('[data-role="chat-list"] > li')].find(
      (item) => role("chat-title", item).textContent === `Chat ${id}`,
    );
    if (!found) throw new Error(`No chat ${id}`);
    return found;
  };
  const more = (id: string) => role<HTMLButtonElement>("chat-more", row(id));
  const menus = () => [...root.querySelectorAll<HTMLElement>('[data-role="chat-menu"]')];
  const entries = () => [
    ...root.querySelectorAll<HTMLButtonElement>('[data-role="chat-menu-entry"]'),
  ];
  const words = () => entries().map((entry) => entry.textContent);
  const entry = (name: string) => {
    const found = entries().find((item) => item.textContent === name);
    if (!found) throw new Error(`No ${name}`);
    return found;
  };
  const press = (key: string, more: KeyboardEventInit = {}) => {
    const event = new KeyboardEvent("keydown", { key, bubbles: true, cancelable: true, ...more });
    document.activeElement?.dispatchEvent(event);
    return event;
  };
  const pause = () => vi.advanceTimersByTime(PAUSE + 50);
  const field = () => root.querySelector<HTMLInputElement>('[data-role="chat-new-title"]');
  const rename = (id: string): HTMLInputElement => {
    more(id).click();
    pause();
    entry("Rename").click();
    const input = field();
    if (!input) throw new Error("No field");
    return input;
  };

  beforeEach(() => {
    vi.useFakeTimers({
      toFake: [
        "setTimeout",
        "clearTimeout",
        "requestAnimationFrame",
        "cancelAnimationFrame",
        "performance",
      ],
    });
    Element.prototype.scrollIntoView = () => {};
    // Anew, so that the page looks at its buttons by these timers from the beginning.
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, reload: () => {} });
    connection.chats.update(chat("a", 1));
    connection.chats.update(chat("b", 2));
  });
  afterEach(() => {
    vi.useRealTimers();
    delete (Element.prototype as Partial<Element>).scrollIntoView;
  });

  it("UI-60: opens with the button or a right click and holds what can be done", () => {
    expect(more("a").getAttribute("aria-label")).toBe("Actions for the chat Chat a");
    expect(more("a").getAttribute("aria-haspopup")).toBe("menu");
    more("a").click();
    expect(words()).toEqual(["Rename", "Pin", "Archive", "Delete…"]);
    expect(menus()[0]?.parentElement).toBe(row("a"));
    expect(more("a").getAttribute("aria-expanded")).toBe("true");
    more("a").click();
    expect(menus()).toEqual([]);
    expect(more("a").getAttribute("aria-expanded")).toBe("false");

    connection.chats.update(chat("b", 2, { pinned: true }));
    const click = new MouseEvent("contextmenu", { bubbles: true, cancelable: true });
    role("chat-title", row("b")).dispatchEvent(click);
    expect(click.defaultPrevented).toBe(true);
    expect(words()).toEqual(["Rename", "Unpin", "Archive", "Delete…"]);
    expect(menus()[0]?.parentElement).toBe(row("b"));
    // Only one at a time.
    more("a").click();
    expect(menus()).toHaveLength(1);
    expect(connection.opened).toEqual([]);
  });

  it("UI-39: its entries do nothing at first, and the focus is on none of them", () => {
    more("a").click();
    expect(document.activeElement).toBe(menus()[0]);
    entry("Pin").click();
    expect(connection.asked).toEqual([]);
    pause();
    entry("Pin").click();
    expect(connection.asked).toEqual([["pin", "a", true]]);
    expect(menus()).toEqual([]);

    // Opened again on another chat, they wait again.
    more("b").click();
    entry("Pin").click();
    expect(connection.asked).toHaveLength(1);
  });

  it("UI-60: works with the keyboard; Esc closes it and gives the focus back", () => {
    more("a").click();
    press("ArrowDown");
    expect(document.activeElement).toBe(entry("Rename"));
    press("ArrowDown");
    expect(document.activeElement).toBe(entry("Pin"));
    press("ArrowDown");
    expect(document.activeElement).toBe(entry("Archive"));
    press("ArrowDown");
    expect(document.activeElement).toBe(entry("Delete…"));
    press("ArrowDown");
    expect(document.activeElement).toBe(entry("Rename"));
    press("ArrowUp");
    expect(document.activeElement).toBe(entry("Delete…"));
    press("Home");
    expect(document.activeElement).toBe(entry("Rename"));
    press("End");
    expect(document.activeElement).toBe(entry("Delete…"));
    press("Escape");
    expect(menus()).toEqual([]);
    expect(document.activeElement).toBe(more("a"));

    more("a").click();
    press("ArrowUp");
    expect(document.activeElement).toBe(entry("Delete…"));
    expect(press("Tab").defaultPrevented).toBe(false);
    expect(menus()).toEqual([]);
  });

  it("UI-60: a press elsewhere closes it", () => {
    more("a").click();
    menus()[0]?.dispatchEvent(new Event("pointerdown", { bubbles: true }));
    expect(menus()).toHaveLength(1);
    document.body.dispatchEvent(new Event("pointerdown", { bubbles: true }));
    expect(menus()).toEqual([]);
  });

  it("UI-60: acts on the chat it was opened on when the list moves, and closes when that chat is gone", () => {
    more("a").click();
    press("ArrowDown");
    pause();
    connection.chats.update(chat("a", 3));
    connection.chats.update(chat("c", 4));
    expect(titles()).toEqual(["Chat c", "Chat a", "Chat b"]);
    expect(document.activeElement).toBe(entry("Rename"));
    entry("Pin").click();
    expect(connection.asked).toEqual([["pin", "a", true]]);

    more("a").click();
    connection.chats.read();
    connection.chats.page({
      type: "session.list.page",
      sessions: [chat("b", 2)],
      next_cursor: null,
    });
    expect(menus()).toEqual([]);
  });

  it("UI-5: is not there without a connection", () => {
    more("a").click();
    connection.change({ state: "lost" });
    expect(menus()).toEqual([]);
    expect(more("a").disabled).toBe(true);
    const click = new MouseEvent("contextmenu", { bubbles: true, cancelable: true });
    row("a").dispatchEvent(click);
    expect(menus()).toEqual([]);
  });

  it("UI-21: a pinned chat carries a mark and stands above the others", () => {
    connection.chats.update(chat("a", 1, { pinned: true }));
    expect(titles()).toEqual(["Chat a", "Chat b"]);
    expect(role("chat-pinned", row("a")).getAttribute("aria-label")).toBe("Pinned");
    expect(row("b").querySelector('[data-role="chat-pinned"]')).toBeNull();
  });

  describe("the archive", () => {
    const toggle = () => role<HTMLButtonElement>("archive-toggle");
    const archived = () => role("archive-list");
    const inArchive = () =>
      [...archived().querySelectorAll('[data-role="chat-title"]')].map(
        (title) => title.textContent,
      );
    const inList = () =>
      [...role("chat-list").querySelectorAll('[data-role="chat-title"]')].map(
        (title) => title.textContent,
      );
    const choiceIn = (list: HTMLElement) => role<HTMLButtonElement>("chat-choice", list);

    it("UI-62: is not there without archived chats, and folded at first", () => {
      expect(toggle().hidden).toBe(true);
      expect(archived().hidden).toBe(true);

      connection.chats.update(chat("a", 1, { archived: true }));
      expect(toggle().hidden).toBe(false);
      expect(toggle().textContent).toBe("Archived (1)");
      expect(toggle().getAttribute("aria-expanded")).toBe("false");
      expect(archived().hidden).toBe(true);
      expect(inList()).toEqual(["Chat b"]);

      connection.chats.update(chat("b", 2, { archived: true }));
      expect(toggle().textContent).toBe("Archived (2)");
      expect(role("chats-none").hidden).toBe(true);
    });

    it("UI-62: unfolds in place, sorted as the list is, and a chat in it can be chosen", () => {
      connection.chats.update(chat("c", 3, { archived: true }));
      connection.chats.update(chat("d", 4, { archived: true }));
      toggle().click();
      expect(toggle().getAttribute("aria-expanded")).toBe("true");
      expect(archived().hidden).toBe(false);
      expect(inArchive()).toEqual(["Chat d", "Chat c"]);
      expect(inList()).toEqual(["Chat b", "Chat a"]);

      connection.chats.setSort("title");
      expect(inArchive()).toEqual(["Chat c", "Chat d"]);
      choiceIn(archived()).click();
      expect(connection.opened).toEqual(["c"]);
      connection.chats.show("c");
      expect(inArchive()).toEqual(["Chat c", "Chat d"]);
      expect(choiceIn(archived()).getAttribute("aria-current")).toBe("true");

      toggle().click();
      expect(archived().hidden).toBe(true);
    });

    it("UI-60: Archive and Unarchive send what is chosen; an archived chat has no Pin", () => {
      more("a").click();
      pause();
      expect(words()).toEqual(["Rename", "Pin", "Archive", "Delete…"]);
      entry("Archive").click();

      connection.chats.update(chat("a", 1, { archived: true }));
      toggle().click();
      role("chat-more", archived()).click();
      pause();
      expect(words()).toEqual(["Rename", "Unarchive", "Delete…"]);
      entry("Unarchive").click();
      expect(connection.asked).toEqual([
        ["archive", "a", true],
        ["archive", "a", false],
      ]);
      connection.chats.update(chat("a", 1));
      expect(toggle().hidden).toBe(true);
      expect(archived().hidden).toBe(true);
      expect(inList()).toEqual(["Chat b", "Chat a"]);
    });

    it("UI-60: Archive is disabled while the chat is busy, also when that changes under the menu", () => {
      connection.chats.update(chat("a", 1, { state: "waiting" }));
      more("a").click();
      pause();
      expect(entry("Archive").disabled).toBe(true);
      press("ArrowDown");
      press("ArrowDown");
      expect(document.activeElement).toBe(entry("Pin"));
      press("ArrowDown");
      expect(document.activeElement).toBe(entry("Delete…"));

      connection.chats.update(chat("a", 1));
      expect(entry("Archive").disabled).toBe(false);
      press("ArrowUp");
      expect(document.activeElement).toBe(entry("Archive"));
      // It can be chosen since now, so it is held like one that has just appeared (UI-39).
      entry("Archive").click();
      expect(connection.asked).toEqual([]);

      connection.chats.update(chat("a", 1, { state: "answering" }));
      expect(entry("Archive").disabled).toBe(true);
      expect(document.activeElement).toBe(menus()[0]);
    });

    it("UI-62: the focus goes with a chat, or to the heading of the folded archive", () => {
      const choice = role<HTMLButtonElement>("chat-choice", row("a"));
      choice.focus();
      connection.chats.update(chat("a", 1, { archived: true }));
      expect(document.activeElement).toBe(toggle());

      toggle().click();
      choice.focus();
      connection.chats.update(chat("a", 1));
      expect(inList()).toEqual(["Chat b", "Chat a"]);
      expect(document.activeElement).toBe(choice);
    });

    it("UI-60: the menu closes when another device moves its chat", () => {
      more("a").click();
      connection.chats.update(chat("a", 1, { archived: true }));
      expect(menus()).toEqual([]);
      expect(document.activeElement).toBe(toggle());
    });

    it("UI-61: a chat that is being renamed goes to the archive when that has ended", () => {
      const input = rename("a");
      input.value = "half a na";
      connection.chats.update(chat("a", 1, { archived: true }));
      expect(toggle().textContent).toBe("Archived (1)");
      expect(role("chat-list").contains(input)).toBe(true);
      expect(document.activeElement).toBe(input);

      connection.chats.update(chat("c", 3));
      expect(document.activeElement).toBe(input);
      expect(input.value).toBe("half a na");

      press("Escape");
      expect(inList()).toEqual(["Chat c", "Chat b"]);
      expect(inArchive()).toEqual(["Chat a"]);
      expect(document.activeElement).toBe(toggle());
    });
  });

  describe("deleting", () => {
    const { showModal, close } = HTMLDialogElement.prototype;
    beforeEach(() => {
      // Not in jsdom; like a browser, it gives the focus to the button that asks for it.
      HTMLDialogElement.prototype.showModal = function () {
        this.open = true;
        this.querySelector<HTMLElement>("[autofocus]")?.focus();
      };
      HTMLDialogElement.prototype.close = function () {
        if (!this.open) return;
        this.open = false;
        this.dispatchEvent(new Event("close"));
      };
    });
    afterEach(() => {
      HTMLDialogElement.prototype.showModal = showModal;
      HTMLDialogElement.prototype.close = close;
    });
    const question = () => root.querySelector<HTMLDialogElement>('[data-role="chat-delete"]');
    const lines = () => [...(question()?.children ?? [])].slice(0, -1).map((p) => p.textContent);
    const ask = (id: string) => {
      more(id).click();
      pause();
      entry("Delete…").click();
    };
    const AGENT =
      "The agent deletes its own record of the chat too, if it can, with whatever was done in it outside Crawdad.";

    it("UI-63: asks first, with the title as text, and Cancel and Esc send nothing", () => {
      connection.chats.update(chat("a", 1, { title: "<b>a</b>" }));
      const button = role("chat-more", role("chat-list").lastElementChild as HTMLElement);
      button.click();
      pause();
      expect(entry("Delete…").hasAttribute("data-apart")).toBe(true);
      entry("Delete…").click();
      expect(lines()).toEqual(['Delete "<b>a</b>"?', "This cannot be undone.", AGENT]);
      expect(question()?.querySelector("b")).toBeNull();
      expect(document.activeElement).toBe(role("chat-delete-no"));
      role("chat-delete-no").click();
      expect(question()).toBeNull();

      button.click();
      pause();
      entry("Delete…").click();
      // What a browser does on Esc.
      question()?.close();
      expect(question()).toBeNull();
      expect(connection.asked).toEqual([]);
    });

    it("UI-39, UI-63: Delete does nothing at first, then sends what the question was asked for", () => {
      connection.chats.update(chat("a", 1, { state: "waiting" }));
      ask("a");
      expect(lines()[2]).toBe("The answer under way is stopped, and an open request is declined.");
      role("chat-delete-yes").click();
      expect(connection.asked).toEqual([]);

      // The question stays about the chat as the owner was shown it.
      connection.chats.update(chat("a", 3));
      pause();
      role("chat-delete-yes").click();
      expect(connection.asked).toEqual([["delete", "a", "waiting 2026-12-19T01:30:00Z"]]);
      expect(question()).toBeNull();

      ask("b");
      role("chat-delete-yes").click();
      expect(connection.asked).toHaveLength(1);
    });

    it("UI-63: asks again when the chat went on, and says so", () => {
      ask("a");
      pause();
      role("chat-delete-yes").click();
      connection.chats.update(chat("a", 5, { state: "answering" }));
      connection.chats.failed("a", { code: "chat_changed", message: "changed" });
      expect(role("chats-failure").hidden).toBe(true);
      expect(lines()).toEqual([
        'Delete "Chat a"?',
        expect.stringContaining("since"),
        "This cannot be undone.",
        "The answer under way is stopped, and an open request is declined.",
        AGENT,
      ]);
      role("chat-delete-yes").click();
      expect(connection.asked).toHaveLength(1);
      pause();
      role("chat-delete-yes").click();
      expect(connection.asked[1]).toEqual(["delete", "a", "answering 2026-12-19T05:30:00Z"]);
      // Said once: another change of the list does not ask anew.
      connection.chats.update(chat("b", 6));
      expect(question()).toBeNull();
    });

    it("UI-63: the question goes when its chat is deleted elsewhere or the connection is lost", () => {
      ask("a");
      connection.chats.remove("b");
      expect(question()).not.toBeNull();
      connection.chats.remove("a");
      expect(question()).toBeNull();

      connection.chats.update(chat("c", 1));
      ask("c");
      connection.change({ state: "lost" });
      expect(question()).toBeNull();
    });

    it.each([
      "agent_record_busy",
      "agent_delete_failed",
      "agent_delete_unknown",
      "chat_not_deleted",
      "chat_deleting",
    ] as const)("UI-64: says at the list why a chat was not deleted: %s", (code) => {
      connection.chats.failed("a", { code, message: "in English" });
      const words = role("chats-failure").textContent;
      expect(words).toMatch(/^Chat a: ./);
      expect(words).not.toContain("in English");
      expect(question()).toBeNull();
    });

    it("UI-64: says that the agent keeps its record, until the owner goes on", () => {
      connection.chats.update(chat("a", 1, { title: "<i>a</i>" }));
      connection.chats.remove("a", true);
      const said = role("chat-record-left");
      expect(said.textContent).toBe(
        "<i>a</i>: deleted in Crawdad. The agent still has its own record of it.",
      );
      expect(said.querySelector("i")).toBeNull();
      connection.chats.forgetOutcome();
      expect(said.childNodes).toHaveLength(0);
    });
  });

  describe("subchats", () => {
    const sub = (id: string, main: string, hour: number, state: SessionSummary["state"] = "idle") =>
      connection.chats.update(
        chat(id, hour, { main_session_id: main, without_fork: false, state }),
      );
    const rowOf = (id: string) => {
      const found = [...root.querySelectorAll<HTMLElement>("li")].find(
        (item) => item.querySelector('[data-role="chat-title"]')?.textContent === `Chat ${id}`,
      );
      if (!found) throw new Error(`No chat ${id}`);
      return found;
    };
    const under = (id: string) =>
      [...role("subchats", rowOf(id)).children].map((item) => role("chat-title", item).textContent);
    const toggle = (id: string) => role<HTMLButtonElement>("subchats-toggle", rowOf(id));
    const marks = (id: string) =>
      [...rowOf(id).querySelectorAll<HTMLElement>('[data-role="subchats-mark"]')].map((one) => [
        one.dataset["chatState"],
        one.textContent,
      ]);

    beforeEach(() => {
      sub("a1", "a", 3);
      sub("a2", "a", 4);
    });

    it("UI-68: are a list in the row of their main chat; other chats have none", () => {
      expect(titles()).toEqual(["Chat a", "Chat a2", "Chat a1", "Chat b"]);
      expect(under("a")).toEqual(["Chat a2", "Chat a1"]);
      expect(role("subchats", rowOf("a")).tagName).toBe("OL");
      expect(role("subchats", rowOf("a")).getAttribute("aria-label")).toBe(
        "Subchats of the chat Chat a",
      );
      // Painted over the choice, which would take the press when it is disabled.
      expect(role("chat-choice", rowOf("a")).nextElementSibling).toBe(toggle("a"));
      expect(toggle("b").hidden).toBe(true);
      expect(role("subchats", rowOf("b")).hidden).toBe(true);
      choices()[1]?.click();
      expect(connection.opened).toEqual(["a2"]);
    });

    it("UI-68, STYLE-4: the group folds and unfolds in place", () => {
      expect(toggle("a").getAttribute("aria-expanded")).toBe("true");
      expect(role("subchats", rowOf("a")).hidden).toBe(false);
      toggle("a").click();
      expect(toggle("a").getAttribute("aria-expanded")).toBe("false");
      expect(role("subchats", rowOf("a")).hidden).toBe(true);
      // A change of the list leaves it folded.
      sub("a1", "a", 5);
      expect(role("subchats", rowOf("a")).hidden).toBe(true);
      toggle("a").click();
      expect(role("subchats", rowOf("a")).hidden).toBe(false);
    });

    it("UI-68: a folded group shows how many subchats wait and answer", () => {
      sub("a1", "a", 3, "waiting");
      sub("a2", "a", 4, "answering");
      sub("a3", "a", 5, "answering");
      expect(marks("a")).toEqual([]);
      toggle("a").click();
      expect(marks("a")).toEqual([
        ["waiting", "1 waiting for you"],
        ["answering", "2 answering…"],
      ]);
      sub("a1", "a", 3);
      expect(marks("a")).toEqual([["answering", "2 answering…"]]);
      sub("a2", "a", 4);
      sub("a3", "a", 5);
      expect(marks("a")).toEqual([]);
    });

    it("UI-68: showing a subchat unfolds its group, which can be folded again", () => {
      toggle("a").click();
      connection.chats.show("b");
      expect(role("subchats", rowOf("a")).hidden).toBe(true);
      connection.chats.show("a1");
      expect(role("subchats", rowOf("a")).hidden).toBe(false);
      toggle("a").click();
      sub("a2", "a", 6);
      expect(role("subchats", rowOf("a")).hidden).toBe(true);
    });

    it("UI-68, UI-62: go into the archive in the row of the main chat, and are counted there", () => {
      const away = { archived: true };
      connection.chats.update(chat("a", 1, away));
      connection.chats.update(
        chat("a1", 3, { ...away, main_session_id: "a", without_fork: false }),
      );
      connection.chats.update(
        chat("a2", 4, { ...away, main_session_id: "a", without_fork: false }),
      );
      expect(role("archive-toggle").textContent).toBe("Archived (3)");
      expect(role("archive-list").children).toHaveLength(1);
      expect(under("a")).toEqual(["Chat a2", "Chat a1"]);
    });

    it("UI-68: one archived alone has a row of its own that names its main chat", () => {
      connection.chats.update(
        chat("a1", 3, { archived: true, main_session_id: "a", without_fork: false }),
      );
      expect(under("a")).toEqual(["Chat a2"]);
      const archived = role("archive-list").children;
      expect(archived).toHaveLength(1);
      expect(role("chat-subchat-of", archived[0]).textContent).toBe("Subchat of Chat a");
      expect(role("main-chat", archived[0]).textContent).toBe("Chat a");
      // Whole on hovering, as the row may cut it off.
      expect(role("chat-subchat-of", archived[0]).title).toBe("Subchat of Chat a");
      connection.chats.update(chat("a", 1, { title: "<b>New</b>" }));
      expect(role("main-chat", archived[0]).textContent).toBe("<b>New</b>");
      expect(root.querySelector("b")).toBeNull();
    });

    it("UI-68: one whose main chat is gone is an ordinary chat", () => {
      connection.chats.remove("a");
      expect(titles()).toEqual(["Chat a2", "Chat a1", "Chat b"]);
      expect(role("chat-list").children).toHaveLength(3);
      expect(root.querySelector('[data-role="main-chat"]')).toBeNull();
    });

    it("UI-60: the menu of a subchat has no Pin, and opens for it alone", () => {
      const click = new MouseEvent("contextmenu", { bubbles: true, cancelable: true });
      role("chat-title", rowOf("a1")).dispatchEvent(click);
      expect(words()).toEqual(["Rename", "Archive", "Delete…"]);
      expect(menus()).toHaveLength(1);
      expect(menus()[0]?.parentElement).toBe(rowOf("a1"));
    });

    it("UI-61: a new name is typed undisturbed while the chats move", () => {
      role<HTMLButtonElement>("chat-more", rowOf("a1")).click();
      pause();
      entry("Rename").click();
      const input = field();
      if (!input) throw new Error("No field");
      input.value = "typing";
      let left = 0;
      input.addEventListener("blur", () => left++);

      sub("a1", "a", 7);
      connection.chats.update(chat("b", 8));
      // The whole group goes into the archive, which is folded.
      for (const [id, main] of [["a"], ["a1", "a"], ["a2", "a"]] as const) {
        const more = main === undefined ? {} : { main_session_id: main, without_fork: false };
        connection.chats.update(chat(id, 1, { archived: true, ...more }));
      }
      expect(document.activeElement).toBe(input);
      expect(input.value).toBe("typing");
      expect(input.closest("[hidden]")).toBeNull();
      expect(left).toBe(0);
      press("Escape");
      expect(field()).toBeNull();
      expect(role("chat-list").children).toHaveLength(1);
      expect(under("a")).toHaveLength(2);
      expect(document.activeElement).toBe(role("archive-toggle"));
    });

    it("UI-61, LAYOUT-9: a renamed chat stays in its list also while the column is folded", () => {
      role<HTMLButtonElement>("chat-more", rowOf("a1")).click();
      pause();
      entry("Rename").click();
      const column = root.querySelector("cd-chat-list")?.parentElement;
      if (!column) throw new Error("No column");
      column.hidden = true;
      sub("a1", "a", 7);
      const away = { archived: true, main_session_id: "a", without_fork: false };
      connection.chats.update(chat("a1", 3, away));
      column.hidden = false;
      expect(field()?.closest("[hidden]")).toBeNull();
      expect(field()?.closest("li")?.parentElement).toBe(role("subchats", rowOf("a")));
    });

    it("UI-61: a renamed main chat stays while the archive takes its group chat by chat", () => {
      connection.chats.setSort("created");
      connection.chats.remove("a2");
      connection.chats.update(chat("c", 9));
      role<HTMLButtonElement>("chat-more", rowOf("a")).click();
      pause();
      entry("Rename").click();
      role("chat-choice", rowOf("a1")).focus();

      connection.chats.update(chat("a", 1, { archived: true }));
      expect(document.activeElement).toBe(role("chat-choice", rowOf("a1")));
      expect(rowOf("a1").parentElement).toBe(role("chat-list"));
      expect(under("a")).toEqual([]);
    });

    it("UI-68: the focus stays in sight when its row does not", () => {
      role("chat-choice", rowOf("b")).focus();
      sub("b", "a", 2);
      expect(document.activeElement).toBe(role("chat-choice", rowOf("b")));
      // Archived alone, then back into a group that is folded.
      const lone = { main_session_id: "a", without_fork: false };
      connection.chats.update(chat("b", 2, { archived: true, ...lone }));
      expect(document.activeElement).toBe(role("archive-toggle"));
      role("archive-toggle").click();
      toggle("a").click();
      role("chat-choice", rowOf("b")).focus();
      sub("b", "a", 2);
      expect(document.activeElement).toBe(toggle("a"));
      // The last subchats are gone, and the button with them.
      for (const id of ["a1", "a2", "b"]) connection.chats.remove(id);
      expect(document.activeElement).toBe(role("chat-choice", rowOf("a")));
    });
  });

  it("UI-61: Rename puts a field in the row, and Enter sends the name", () => {
    connection.chats.update(chat("a", 1, { state: "waiting" }));
    const input = rename("a");
    expect(document.activeElement).toBe(input);
    expect(input.value).toBe("Chat a");
    expect(input.selectionEnd).toBe(6);
    const own = row("a");
    expect(role("chat-title", own).hidden).toBe(true);
    expect(role("chat-more", own).hidden).toBe(true);
    // UI-20: the mark stays in sight.
    expect(role("chat-mark", own).textContent).toBe("Waiting for you");

    input.value = "Release notes";
    press("Enter", { isComposing: true });
    expect(field()).toBe(input);
    press("Enter");
    expect(connection.asked).toEqual([["rename", "a", "Release notes"]]);
    expect(field()).toBeNull();
    expect(role("chat-title", own).hidden).toBe(false);
    expect(document.activeElement).toBe(role("chat-choice", own));
  });

  it("SES-6, UI-61: the field of a chat without a title is empty", () => {
    connection.chats.update(chat("a", 1, { title: "" }));
    root.querySelector<HTMLElement>('[aria-label="Actions for the chat Picture"]')?.click();
    pause();
    entry("Rename").click();
    expect(field()?.value).toBe("");
  });

  it("UI-61: Esc and an empty field send nothing", () => {
    rename("a").value = "x";
    press("Escape");
    expect(field()).toBeNull();
    rename("a").value = "   ";
    press("Enter");
    expect(field()).toBeNull();
    expect(connection.asked).toEqual([]);
    expect(titles()).toEqual(["Chat b", "Chat a"]);
  });

  it("UI-61: neither the list nor the connection disturbs what the owner types", () => {
    const input = rename("a");
    input.value = "half a na";
    input.setSelectionRange(4, 6);
    let left = 0;
    input.addEventListener("blur", () => left++);
    connection.chats.update(chat("a", 3, { title: "From the phone" }));
    connection.chats.update(chat("c", 4));
    connection.chats.setSort("title");
    connection.chats.setSort("created");
    expect(document.activeElement).toBe(input);
    expect(left).toBe(0);
    expect(input.value).toBe("half a na");
    expect([input.selectionStart, input.selectionEnd]).toEqual([4, 6]);

    connection.change({ state: "lost" });
    press("Enter");
    expect(field()?.value).toBe("half a na");
    connection.change({ state: "connected" });
    press("Enter");
    expect(connection.asked).toEqual([["rename", "a", "half a na"]]);
  });

  it("UI-61: a title cut by its row is whole in its tooltip", () => {
    const title = "A very long title that no row can hold, whatever its width";
    connection.chats.update(chat("a", 3, { title }));
    expect(choices()[0]?.querySelector<HTMLElement>("[data-role=chat-title]")?.title).toBe(title);
  });

  it("UI-64: says at the list why a chat was not changed, until the owner goes on", () => {
    const failure = role("chats-failure");
    expect(failure.hidden).toBe(true);
    connection.chats.failed("a", { code: "chat_not_saved", message: "disk" });
    expect(failure.hidden).toBe(false);
    expect(failure.getAttribute("role")).toBe("alert");
    expect(failure.textContent).toBe("Chat a: The change of the chat could not be saved.");
    connection.chats.failed("gone", { code: "chat_not_saved", message: "disk" });
    expect(failure.textContent).toBe("The change of the chat could not be saved.");
    connection.chats.forgetOutcome();
    expect(failure.hidden).toBe(true);
    expect(failure.textContent).toBe("");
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
