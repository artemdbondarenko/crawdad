import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type ConversationEntry,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const yes = (): boolean => true;

/** Plays the connection: the page only listens to it here. */
class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: false,
  };
  private readonly listeners = new Set<(conversation: Conversation) => void>();
  readonly start = (): void => {};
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
  readonly openChat = yes;
  readonly loadOlder = yes;

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of this.listeners) listener(this.conversation);
  }
}

const user = (text: string): ConversationEntry => ({ kind: "user", text });
const agent = (
  text: string,
  ...requests: Array<[string, "open" | "closed"]>
): ConversationEntry => ({
  kind: "agent",
  id: "m1",
  text,
  complete: false,
  items: requests.map(([requestId, state]) => ({
    kind: "request",
    requestId,
    toolKind: "execute",
    title: "Run",
    details: "",
    options: [{ id: "allow", label: "Allow", kind: "allow_once" }],
    state,
  })),
});

let connection: FakeConnection;
let main: HTMLElement;
let content: number;
/** The height once the new entries are drawn. */
let next: number;
let room: number;
let top: number;

/** Shows the entries in a conversation that is now `height` high. */
function show(height: number, ...entries: ConversationEntry[]): void {
  next = height;
  connection.change({ entries });
}

function mount(): void {
  const root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  mountPage(root, BUILTIN_LAYOUT, { connection, reload: () => {} });
  main = root.querySelector<HTMLElement>('[data-role="history"]') as HTMLElement;
  main.setAttribute("style", "overflow-y: auto");
  // jsdom has no layout: the history is as high as the test says once the new entries are drawn.
  content = next = 500;
  room = 500;
  top = 0;
  const list = root.querySelector('[data-role="messages"]') as HTMLElement;
  // Every change of the entries changes something in the list, and the height follows.
  const drawn = new MutationObserver(() => {});
  drawn.observe(list, { subtree: true, childList: true, characterData: true, attributes: true });
  const height = (): number => {
    if (drawn.takeRecords().length > 0) content = next;
    return content;
  };
  Object.defineProperty(main, "scrollHeight", { get: height });
  Object.defineProperty(main, "clientHeight", { get: () => room });
  Object.defineProperty(main.parentElement, "clientHeight", {
    get: () =>
      room +
      (main.parentElement?.querySelector<HTMLElement>('[data-role="question-anchor"]')
        ?.offsetHeight ?? 0),
  });
  Object.defineProperty(main, "scrollTop", {
    get: () => Math.min(top, height() - room),
    set: (value: number) => {
      top = Math.max(0, Math.min(value, height() - room));
    },
  });
}
const code = (lines: number): string => `\`\`\`\n${"x\n".repeat(lines)}`;
const press = (role: string): void => {
  next = role === "code-more" ? 1500 : 900;
  main.querySelector<HTMLElement>(`[data-role="${role}"]`)?.click();
};

beforeEach(mount);
afterEach(() => document.body.replaceChildren());

describe("following the answer", () => {
  it("UI-38: stays at the end as the answer grows", () => {
    show(600, user("a"), agent("1"));
    expect(main.scrollTop).toBe(100);
    show(900, user("a"), agent("1 2"));
    expect(main.scrollTop).toBe(400);
  });

  it("UI-38: stays where the owner scrolled to, and follows again from the end", () => {
    show(900, user("a"), agent("1"));
    main.scrollTop = 300;
    show(1000, user("a"), agent("1 2"));
    expect(main.scrollTop).toBe(300);
    main.scrollTop = 500;
    show(1100, user("a"), agent("1 2 3"));
    expect(main.scrollTop).toBe(600);
  });

  it("UI-38: goes to a new request, then stays while it is open", () => {
    show(900, user("a"), agent("1"));
    show(1500, user("a"), agent("1", ["r1", "open"]));
    expect(main.scrollTop).toBe(1000);
    show(1700, user("a"), agent("1 2", ["r1", "open"]));
    expect(main.scrollTop).toBe(1000);
    show(1800, user("a"), agent("1 2", ["r1", "open"], ["r2", "open"]));
    expect(main.scrollTop).toBe(1000);
  });

  it("UI-38: follows on once the request is closed, unless the owner has scrolled up", () => {
    show(1500, user("a"), agent("1", ["r1", "open"]));
    show(1700, user("a"), agent("1 2", ["r1", "open"]));
    show(1700, user("a"), agent("1 2", ["r1", "closed"]));
    expect(main.scrollTop).toBe(1200);

    show(1900, user("a"), agent("1 2", ["r1", "closed"], ["r2", "open"]));
    main.scrollTop = 900;
    show(2000, user("a"), agent("1 2", ["r1", "closed"], ["r2", "closed"]));
    expect(main.scrollTop).toBe(900);
  });

  it("UI-38: shows the end after the owner sent a text", () => {
    show(900, user("a"), agent("1"));
    main.scrollTop = 0;
    show(1000, user("a"), agent("1"), user("b"));
    expect(main.scrollTop).toBe(500);
  });

  const half = (entry: ConversationEntry): ConversationEntry =>
    entry.kind === "agent" ? { ...entry, beginningMissing: true } : entry;

  it("UI-25, UI-50: the text that comes in place of the loading line moves nothing below it", () => {
    show(1200, half(agent("b")), user("c"));
    expect(main.scrollTop).toBe(700);
    main.scrollTop = 600;
    // The first entry stays the same one: the timeline begins with this answer.
    show(3000, agent("a b"), user("c"));
    expect(main.scrollTop).toBe(2400);
    // It only grows from now on.
    show(3100, agent("a b"), user("c"), user("d"));
    expect(main.scrollTop).toBe(2600);
  });

  it("UI-38, UI-50: at the end, the end stays in sight when the text has come", () => {
    show(600, half(agent("b")));
    show(3000, user("q"), agent("a b"));
    expect(main.scrollTop).toBe(2500);
    show(3100, user("q"), agent("a b c"));
    expect(main.scrollTop).toBe(2600);
  });

  it("UI-38, UI-50: an open request stays where it is when the text under it has come", () => {
    show(1200, half(agent("b", ["r1", "open"])));
    main.scrollTop = 100;
    const box = main.querySelector('[data-role="request"]') as HTMLElement;
    // An older entry 80 high comes above it, and much text under it.
    const older = (): number => (main.querySelectorAll("li").length > 1 ? 80 : 0);
    box.getBoundingClientRect = () => ({ top: 150 + older() - top, left: 0 }) as DOMRect;
    show(4000, user("q"), agent("a b", ["r1", "open"]));
    expect(main.scrollTop).toBe(180);
  });

  it("UI-38, UI-48: unfolding moves nothing, and the end is followed again only from the end", () => {
    connection.change({ markdownVersion: "1.0" });
    show(900, user("a"), agent(code(40)));
    expect(main.scrollTop).toBe(400);
    press("code-more");
    expect(main.scrollTop).toBe(400);
    show(1600, user("a"), agent(code(50)));
    expect(main.scrollTop).toBe(400);
    main.scrollTop = 1100;
    show(1700, user("a"), agent(code(60)));
    expect(main.scrollTop).toBe(1200);
  });

  it("UI-48: after folding, the beginning of the block is in sight", () => {
    connection.change({ markdownVersion: "1.0" });
    show(900, user("a"), agent(code(40)));
    press("code-more");
    const block = main.querySelector('[data-role="code-block"]') as HTMLElement;
    const rect = (y: number) => () => ({ top: y, left: 0 }) as DOMRect;
    main.getBoundingClientRect = rect(50);
    main.scrollTop = 900;
    // It began 700 above the edge of what scrolls.
    block.getBoundingClientRect = rect(-650);
    content = next = 1500;
    main.querySelector<HTMLElement>('[data-role="code-fold"]')?.click();
    expect(main.scrollTop).toBe(200);

    // A beginning that is in sight stays where it is.
    press("code-more");
    block.getBoundingClientRect = rect(60);
    main.querySelector<HTMLElement>('[data-role="code-fold"]')?.click();
    expect(main.scrollTop).toBe(200);
  });

  it("UI-38: a window that got lower does not end the following", () => {
    show(900, user("a"), agent("1"));
    room = 300;
    show(950, user("a"), agent("1 2"));
    expect(main.scrollTop).toBe(650);
  });

  it("UI-38: keeps the end in sight when the room gets smaller, not while a request is open", () => {
    let resize = (): void => {};
    class FakeObserver {
      constructor(callback: () => void) {
        resize = callback;
      }
      observe(): void {}
      disconnect(): void {}
    }
    Object.assign(window, { ResizeObserver: FakeObserver });
    try {
      mount();
      show(900, user("a"), agent("1"));
      room = 300;
      resize();
      expect(main.scrollTop).toBe(600);
      main.scrollTop = 100;
      room = 250;
      resize();
      expect(main.scrollTop).toBe(100);

      main.scrollTop = 650;
      show(1000, user("a"), agent("1", ["r1", "open"]));
      expect(main.scrollTop).toBe(750);
      room = 200;
      resize();
      expect(main.scrollTop).toBe(750);
    } finally {
      delete (window as Partial<Window & typeof globalThis>).ResizeObserver;
    }
  });

  it("LAYOUT-9, UI-38: hidden, it forgets neither the place of the owner nor a chat chosen meanwhile", () => {
    let resize = (): void => {};
    class FakeObserver {
      constructor(callback: () => void) {
        resize = callback;
      }
      observe(): void {}
      disconnect(): void {}
    }
    Object.assign(window, { ResizeObserver: FakeObserver });
    try {
      mount();
      const around = main.closest("[data-slot]") as HTMLElement;
      /** Hidden, it has no height; shown again, it is where the page puts it back. */
      const hide = (hidden: boolean, place = 0, height = 1000): void => {
        around.hidden = hidden;
        room = hidden ? 0 : 500;
        content = next = hidden ? 0 : height;
        main.scrollTop = place;
        resize();
      };
      show(1000, user("a"), agent("1"));
      main.scrollTop = 100;
      show(1000, user("a"), agent("1 2"));
      hide(true);
      show(0, user("a"), agent("1 2 3"));
      hide(false, 100);
      expect(main.scrollTop).toBe(100);

      main.scrollTop = 500;
      show(1000, user("a"), agent("1 2 3 4"));
      hide(true);
      show(0, user("a"), agent("1 2 3 4 5"));
      // Where the end was then; what came since is below it.
      hide(false, 500, 1200);
      expect(main.scrollTop).toBe(700);

      hide(true);
      connection.change({ visit: 1, entries: [] });
      show(0, user("b"), agent("1"));
      hide(false, 100);
      expect(main.scrollTop).toBe(500);

      // A request came: the owner who was at the end sees it, the one who read above stays there.
      let shown = 0;
      const anchor = around.querySelector("[data-role=question-anchor]");
      Element.prototype.scrollIntoView = () => {
        // The room above is taken by then.
        expect(anchor?.hasAttribute("data-reserved")).toBe(true);
        shown++;
      };
      hide(true);
      show(0, user("b"), agent("1", ["r1", "open"]));
      hide(false, 500, 1200);
      expect(shown).toBe(1);
      show(1200, user("b"), agent("1", ["r1", "closed"]));
      main.scrollTop = 100;
      main.dispatchEvent(new Event("scroll"));
      hide(true);
      main.dispatchEvent(new Event("scroll"));
      show(0, user("b"), agent("1", ["r1", "closed"], ["r2", "open"]));
      hide(false, 100, 1200);
      expect([shown, main.scrollTop]).toEqual([1, 100]);

      // The field may be in sight without the conversation: what the owner sends brings them to the end.
      hide(true);
      show(0, user("b"), agent("1"), user("c"));
      hide(false, 100, 1200);
      expect(main.scrollTop).toBe(700);
    } finally {
      delete (window as Partial<Window & typeof globalThis>).ResizeObserver;
    }
  });

  it("UI-22, UI-38: in a chat that is chosen, an open request stays shown from its beginning", () => {
    const proto = Element.prototype as Partial<Element>;
    proto.scrollIntoView = () => {
      main.scrollTop = 200;
    };
    connection.change({ visit: 1, entries: [] });
    show(1500, user("a"), agent("", ["r1", "open"]));
    show(1600, user("a"), agent("1", ["r1", "open"]));
    expect(main.scrollTop).toBe(200);
    show(1700, user("a"), agent("1", ["r1", "closed"]));
    expect(main.scrollTop).toBe(200);
    delete proto.scrollIntoView;
  });
});

describe("pinned question", () => {
  const bar = () =>
    main.parentElement?.querySelector('[data-role="pinned-question"]') as HTMLElement;
  function geometry() {
    const edge = () => (bar().parentElement?.hasAttribute("data-reserved") ? 70 : 20);
    main.getBoundingClientRect = () => new DOMRect(0, edge(), 400, room);
    bar().getBoundingClientRect = () => new DOMRect(0, 20, 400, 50);
    for (const [i, entry] of main.querySelectorAll("li[data-kind]").entries()) {
      entry.getBoundingClientRect = () =>
        new DOMRect(0, edge() + i * 100 - main.scrollTop, 400, i === 3 ? 700 : 100);
    }
  }
  function scroll(value: number) {
    main.scrollTop = value;
    main.dispatchEvent(new Event("scroll"));
  }
  it("UI-56, UI-58: tracks both directions and jumps to the right occurrence of repeated text", () => {
    const earlier = { ...agent("first"), id: "m0" };
    show(1000, user("same"), earlier, user("same"), agent("last"));
    geometry();
    scroll(300);
    expect(bar().hidden).toBe(false);
    const targets = main.querySelectorAll<HTMLElement>('li[data-kind="user"]');
    const jumps: number[] = [];
    targets.forEach((element, i) => {
      element.scrollIntoView = () => jumps.push(i);
    });
    const jump = bar().querySelector("button") as HTMLElement;
    jump.click();
    scroll(299);
    expect(bar().hidden).toBe(true);
    scroll(120);
    jump.click();
    expect(jumps).toEqual([1, 0]);
    connection.change({ visit: 2, entries: [] });
    expect(bar().textContent).not.toContain("same");
    expect(bar().hidden).toBe(true);
  });
  it("UI-48, UI-59: folding leaves the first line below the pinned question", () => {
    connection.change({ markdownVersion: "1.0" });
    show(1000, user("code"), agent(code(40)));
    geometry();
    scroll(180);
    press("code-more");
    const block = main.querySelector('[data-role="code-block"]') as HTMLElement;
    block.getBoundingClientRect = () => new DOMRect(0, 30, 400, 800);
    press("code-fold");
    expect(main.scrollTop).toBe(140);
  });

  it("UI-59: the question stays outside the scrolling history, including during approvals", () => {
    show(1000, user("Read me"), agent("part", ["r", "open"]));
    geometry();
    scroll(100);
    expect(bar().hidden).toBe(false);
    expect(main.contains(bar())).toBe(false);
    expect(main.querySelector('[data-role="request"]')).not.toBeNull();
    expect(main.getBoundingClientRect().top).toBe(bar().getBoundingClientRect().bottom);
    scroll(151);
    show(1100, user("Read me"), agent("part more", ["r", "open"]));
    expect(main.scrollTop).toBe(151);
    expect(bar().hidden).toBe(false);
    scroll(99);
    expect(bar().hidden).toBe(true);
    expect(main.getBoundingClientRect().top).toBe(70);
  });

  it("UI-56: the reserved row does not make a short conversation scroll", () => {
    show(1000, user("hi"), agent("hello"));
    const row = bar().parentElement as HTMLElement;
    expect(row.hasAttribute("data-reserved")).toBe(true);
    Object.defineProperty(row, "offsetHeight", {
      get: () => (row.hasAttribute("data-reserved") ? 70 : 0),
    });
    room = 950;
    scroll(0);
    expect(row.hasAttribute("data-reserved")).toBe(false);
    room = 1020;
    scroll(0);
    expect(row.hasAttribute("data-reserved")).toBe(false);
  });
  it("UI-56: history loading and reconnecting re-evaluate the preview without a scroll event", () => {
    show(500, agent("reply"));
    expect(bar().hidden).toBe(true);
    show(600, user("original"), agent("reply"));
    geometry();
    show(620, user("original"), agent("reply grows"));
    expect(bar().hidden).toBe(false);
    const widget = bar().closest("cd-conversation") as HTMLElement;
    const parent = widget.parentElement as HTMLElement;
    widget.remove();
    expect(widget.querySelector("[data-role=jump-question]")?.textContent).toBe("");
    parent.append(widget);
    scroll(0);
    expect(bar().hidden).toBe(true);
    scroll(110);
    expect(bar().hidden).toBe(false);
  });
});
