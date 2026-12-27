import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChatRegistry,
  type Conversation,
  type ConversationEntry,
  type PairResponse,
  type RequestItem,
} from "@crawdad/shared";
import { declarationsOf, loadPage, ruleFor as findRule } from "./css.test-helper";
import { BUILTIN_LAYOUT } from "./layout/builtin";
import { mountPage } from "./layout/mount";
import type { ChatConnection } from "./widgets/widget";

/** Plays the connection: the test decides what the conversation looks like and when it changes. */
class FakeConnection implements ChatConnection {
  readonly chats = new ChatRegistry();
  conversation: Conversation = {
    visit: 0,
    state: "connecting",
    entries: [],
    canSend: false,
    canStop: false,
  };
  readonly sent: string[] = [];
  readonly answers: Array<[string, string]> = [];
  stops = 0;
  newChats = 0;
  accepts = true;
  started = 0;
  private readonly listeners = new Set<(conversation: Conversation) => void>();

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  send(text: string): boolean {
    this.sent.push(text);
    return this.accepts;
  }

  start(): void {
    this.started++;
  }

  answer(requestId: string, optionId: string): boolean {
    this.answers.push([requestId, optionId]);
    return true;
  }

  answerPairing(): boolean {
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
  openChat(): boolean {
    return true;
  }
  loadOlder(): boolean {
    return true;
  }
  renameChat(): boolean {
    return true;
  }
  pinChat(): boolean {
    return true;
  }
  archiveChat(): boolean {
    return true;
  }
  deleteChat(): boolean {
    return true;
  }
  newChat(): boolean {
    this.newChats++;
    this.change({ visit: this.conversation.visit + 1, entries: [], canStop: false });
    return true;
  }

  stop(): boolean {
    this.stops++;
    return true;
  }

  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of [...this.listeners]) listener(this.conversation);
  }
}

/** Plays `POST /pair`: records each request and answers when the test says so. */
class FakePairing {
  readonly codes: string[] = [];
  readonly checks: string[] = [];
  private answer: ((response: PairResponse) => void) | undefined;
  private fail: ((error: Error) => void) | undefined;

  readonly fetch = (_url: string, init: RequestInit): Promise<PairResponse> => {
    const body = JSON.parse(init.body as string) as { code: string; check: string };
    this.codes.push(body.code);
    this.checks.push(body.check);
    return new Promise((resolve, reject) => {
      this.answer = resolve;
      this.fail = reject;
    });
  };

  async respond(status: number, error?: string): Promise<void> {
    this.answerNow(status, error);
    await settled();
  }

  /** Answers without waiting for the page, for tests whose clock stands still. */
  answerNow(status: number, error?: string): void {
    this.answer?.({
      status,
      json: () => Promise.resolve(error === undefined ? {} : { error }),
    });
  }

  async goOffline(): Promise<void> {
    this.fail?.(new TypeError("Failed to fetch"));
    await settled();
  }
}

/** Lets the promise callbacks of the page run. */
const settled = () => new Promise((resolve) => setTimeout(resolve, 0));

let root: HTMLElement;
let connection: FakeConnection;
let pairing: FakePairing;
let reloads: number;

function find<T extends Element>(selector: string): T {
  const element = root.querySelector<T>(selector);
  if (!element) throw new Error(`Nothing matches ${selector}`);
  return element;
}

const status = () => find<HTMLElement>("[data-role=status]");
const input = () => find<HTMLTextAreaElement>("[data-role=chat] textarea[name=text]");
const button = () => find<HTMLButtonElement>("[data-role=chat] button[type=submit]");
const pairingForm = () => find<HTMLFormElement>("[data-role=pairing]");
const codeField = () => find<HTMLInputElement>("[data-role=pairing] input[name=code]");
const pairButton = () => find<HTMLButtonElement>("[data-role=pairing] button[type=submit]");
const pairingError = () => find<HTMLElement>("[data-role=pairing-error]");
const pairingWait = () => find<HTMLElement>("[data-role=pairing-wait]");
const chatForm = () => find<HTMLFormElement>("[data-role=chat]");
const newChat = () => find<HTMLButtonElement>("[data-role=new-chat]");

/** The text of an entry without its kind label (`UI-19`). */
function entryText(item: Element): string {
  return [...item.childNodes]
    .filter((node) => !(node instanceof HTMLElement && node.dataset["role"] === "kind-label"))
    .map((node) => node.textContent)
    .join("");
}

function messages(): Array<{ kind: string | undefined; text: string }> {
  return [...root.querySelectorAll<HTMLElement>("[data-role=messages] > li")].map((item) => ({
    kind: item.dataset["kind"],
    text: entryText(item),
  }));
}

/**
 * The declarations of the rule of the page CSS whose selector list contains `selector` exactly, in any
 * layer. The page loads its sheets as files (`HTTP-4`) and jsdom does not apply them, so tests parse them.
 */
const pageSheets = loadPage();

function ruleFor(selector: string): string {
  return declarationsOf(findRule(pageSheets, selector));
}

function submit(text: string): void {
  input().value = text;
  button().click();
}

function mount(): void {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  pairing = new FakePairing();
  reloads = 0;
  mountPage(root, BUILTIN_LAYOUT, {
    connection,
    buttonPauseMs: 0,
    fetch: pairing.fetch,
    reload: () => {
      reloads++;
    },
  });
}

/** Presses a key in the text field, as the browser does; returns whether the page cancelled it. */
function press(key: string, modifiers: KeyboardEventInit = {}): boolean {
  const event = new KeyboardEvent("keydown", {
    key,
    bubbles: true,
    cancelable: true,
    ...modifiers,
  });
  input().dispatchEvent(event);
  return event.defaultPrevented;
}

beforeEach(() => {
  history.replaceState(null, "", "/");
  mount();
});

afterEach(() => {
  vi.useRealTimers();
  history.replaceState(null, "", "/");
});

describe("the page with the built-in layout", () => {
  it("shows the client title in the page and in the window title", () => {
    expect(root.querySelector("h1")?.textContent).toBe("Crawdad (desktop)");
    expect(document.title).toBe("Crawdad (desktop)");
  });

  it("UI-1, UI-5: shows the connecting, connected and lost states", () => {
    expect(status().dataset["state"]).toBe("connecting");
    expect(status().textContent).toBe("Connecting…");

    connection.change({ state: "connected", canSend: true });
    expect(status().dataset["state"]).toBe("connected");
    expect(status().textContent).toBe("Connected");

    connection.change({ state: "lost", canSend: false });
    expect(status().dataset["state"]).toBe("lost");
    expect(status().textContent).toBe("Connection lost");
  });

  it("UI-8: says when the device is not paired or was unpaired, and keeps input disabled", () => {
    connection.change({ state: "unpaired", canSend: false });
    expect(status().dataset["state"]).toBe("unpaired");
    expect(status().textContent).toBe("This device is not paired");
    expect(input().disabled).toBe(true);

    connection.change({ state: "revoked", canSend: false });
    expect(status().dataset["state"]).toBe("revoked");
    expect(status().textContent).toBe("This device was unpaired");
    expect(input().disabled).toBe(true);
  });

  it("UI-1: says that the page must be opened at the printed address, and keeps input disabled", () => {
    connection.change({ state: "wrong_address", canSend: false });

    expect(status().dataset["state"]).toBe("wrong_address");
    expect(status().textContent).toBe(
      "Open this page at the address Crawdad prints when it starts",
    );
    expect(input().disabled).toBe(true);
    expect(pairingForm().hidden).toBe(true);
  });

  it("UI-2: keeps the input disabled until the conversation can take a text", () => {
    expect(input().disabled).toBe(true);
    expect(button().disabled).toBe(true);

    connection.change({ state: "connected", canSend: true });

    expect(input().disabled).toBe(false);
    expect(button().disabled).toBe(false);
  });

  it("UI-2, UI-3, UI-4: sends a text, waits for the answer as it grows, then accepts input again", () => {
    connection.change({ state: "connected", canSend: true });

    // The owner sends a text: it goes to the connection and the field is cleared.
    submit("hello");
    expect(connection.sent).toEqual(["hello"]);
    expect(input().value).toBe("");

    // The text is shown and input is blocked while the answer is on its way.
    connection.change({ entries: [{ kind: "user", text: "hello" }], canSend: false });
    expect(messages()).toEqual([{ kind: "user", text: "hello" }]);
    expect(input().disabled).toBe(true);

    // Parts of the answer grow one message under the text.
    for (const part of ["You", "You said:", "You said: hello"]) {
      connection.change({
        entries: [
          { kind: "user", text: "hello" },
          { kind: "agent", id: "m1", text: part, items: [], complete: false },
        ],
      });
    }
    expect(messages()).toEqual([
      { kind: "user", text: "hello" },
      { kind: "agent", text: "You said: hello" },
    ]);
    expect(input().disabled).toBe(true);

    // The answer is complete: input is available again.
    connection.change({
      entries: [
        { kind: "user", text: "hello" },
        { kind: "agent", id: "m1", text: "You said: hello", items: [], complete: true },
      ],
      canSend: true,
    });
    expect(input().disabled).toBe(false);
    expect(root.querySelector("[data-kind=agent]")?.hasAttribute("data-pending")).toBe(false);
  });

  it("UI-3: marks an answer that is still arriving", () => {
    connection.change({
      state: "connected",
      entries: [{ kind: "agent", id: "m1", text: "You", items: [], complete: false }],
    });

    expect(root.querySelector("[data-kind=agent]")?.hasAttribute("data-pending")).toBe(true);
  });

  it("UI-9: marks an answer cut off by a lost connection as interrupted, not as arriving", () => {
    connection.change({
      state: "lost",
      entries: [
        { kind: "user", text: "hello" },
        { kind: "agent", id: "m1", text: "You", items: [], complete: false, interrupted: true },
      ],
    });

    const answer = find<HTMLElement>("[data-kind=agent]");
    expect(answer.hasAttribute("data-interrupted")).toBe(true);
    expect(answer.hasAttribute("data-pending")).toBe(false);
    expect(answer.querySelector("[data-role=interrupted]")?.textContent).toBe("Interrupted");
    expect(entryText(answer)).toBe("You Interrupted");
  });

  it("STYLE-5, MD-19: renders answers and the owner's texts by the version of the connection, and nothing else", () => {
    connection.change({
      state: "connected",
      markdownVersion: "1.0",
      entries: [
        { kind: "user", text: "# Mine\n\n**mine**" },
        { kind: "agent", id: "m1", text: "# Plan\n\n**bold**", items: [], complete: true },
        { kind: "notice", notice: "mode_agent", mode: "**note**" },
        { kind: "error", error: { message: "**wrong**" } },
      ],
    });

    const answer = find<HTMLElement>("[data-kind=agent]");
    expect(answer.querySelector("h1")?.textContent).toBe("Plan");
    expect(answer.querySelector("p > strong")?.textContent).toBe("bold");
    const mine = find<HTMLElement>("[data-kind=user]");
    expect(mine.querySelector("h1")?.textContent).toBe("Mine");
    expect(mine.querySelector("p > strong")?.textContent).toBe("mine");
    // UI-11: notices and errors stay text.
    expect(messages().slice(2)).toEqual([
      { kind: "notice", text: "Mode: **note**, as the owner chose in the request above." },
      { kind: "error", text: "**wrong**" },
    ]);
    const built = "[data-kind=notice] *, [data-kind=error] *";
    expect(root.querySelectorAll(`:is(${built}):not([data-role=kind-label])`)).toHaveLength(0);
  });

  it("MD-20: without a version the client renders, the owner's text is shown as text", () => {
    for (const markdownVersion of [undefined, "2.0"]) {
      connection.change({
        state: "connected",
        ...(markdownVersion ? { markdownVersion } : {}),
        entries: [{ kind: "user", text: "**mine**" }],
      });

      expect(messages(), markdownVersion).toEqual([{ kind: "user", text: "**mine**" }]);
      expect(root.querySelector("[data-kind=user] strong"), markdownVersion).toBeNull();
    }
  });

  it("MD-21: while an answer grows, the owner's texts are not built again, and equal texts are both shown", () => {
    const grow = (text: string) =>
      connection.change({
        state: "connected",
        markdownVersion: "1.0",
        entries: [
          { kind: "user", text: "# Ask" },
          { kind: "user", text: "**yes**" },
          { kind: "user", text: "**yes**" },
          { kind: "agent", id: "m1", text, items: [], complete: false },
        ],
      });
    grow("a");
    const heading = find<HTMLElement>("[data-kind=user] h1");

    grow("a b");

    // The same element: the owner's text was neither parsed nor built again.
    expect(find<HTMLElement>("[data-kind=user] h1")).toBe(heading);
    const equal = [...root.querySelectorAll("[data-kind=user]")].slice(1);
    expect(equal.map((item) => item.querySelector("strong")?.textContent)).toEqual(["yes", "yes"]);
  });

  it("MD-10, UI-11: a link of the owner shows its address, and markup of the owner stays text", () => {
    connection.change({
      state: "connected",
      markdownVersion: "1.0",
      entries: [
        { kind: "user", text: "See [docs](https://example.com/a) <img src=x onerror=alert(1)>" },
      ],
    });

    const link = find<HTMLAnchorElement>("[data-kind=user] a");
    expect(link.getAttribute("href")).toBe("https://example.com/a");
    expect(link.getAttribute("target")).toBe("_blank");
    expect(link.getAttribute("rel")).toBe("noopener noreferrer");
    expect(messages()).toEqual([
      { kind: "user", text: "See docs (https://example.com/a) <img src=x onerror=alert(1)>" },
    ]);
    expect(root.querySelector("img")).toBeNull();
  });

  it("MD-19, UI-6: the owner's text is rendered anew for another version, and is sent as typed", () => {
    connection.change({ state: "connected", canSend: true, markdownVersion: "1.0" });
    submit("  **bold** `x`  ");
    // The connection gets the typed text, only trimmed; rendering is for the page alone.
    expect(connection.sent).toEqual(["**bold** `x`"]);

    const entries: ConversationEntry[] = [{ kind: "user", text: "**bold**" }];
    connection.change({ entries });
    expect(find<HTMLElement>("[data-kind=user] strong").textContent).toBe("bold");

    connection.change({ markdownVersion: "9.0" });

    expect(messages()).toEqual([{ kind: "user", text: "**bold**" }]);
  });

  it("MD-20: without a version the client renders, an answer is shown as text", () => {
    for (const markdownVersion of [undefined, "2.0"]) {
      connection.change({
        state: "connected",
        ...(markdownVersion ? { markdownVersion } : {}),
        entries: [{ kind: "agent", id: "m1", text: "**bold**", items: [], complete: true }],
      });

      expect(messages(), markdownVersion).toEqual([{ kind: "agent", text: "**bold**" }]);
    }
  });

  it("MD-21: an answer under way is rendered as it grows, the others are not built again", () => {
    const first: ConversationEntry = {
      kind: "agent",
      id: "m1",
      text: "# One",
      items: [],
      complete: true,
    };
    const grow = (text: string) =>
      connection.change({
        state: "connected",
        markdownVersion: "1.0",
        entries: [first, { kind: "agent", id: "m2", text, items: [], complete: false }],
      });
    grow("a **b");
    const heading = find<HTMLElement>("[data-kind=agent] h1");
    expect(messages()[1]?.text).toBe("a **b");

    grow("a **b**\n```sh\nls");

    // The same element: the finished answer was neither parsed nor built again.
    expect(find<HTMLElement>("[data-kind=agent] h1")).toBe(heading);
    const growing = root.querySelectorAll("[data-kind=agent]")[1];
    expect(growing?.querySelector("strong")?.textContent).toBe("b");
    expect(growing?.querySelector("pre")?.textContent).toBe("ls");
  });

  it("MD-19, MD-20: an answer is rendered anew when a new connection says another version", () => {
    const entries: ConversationEntry[] = [
      { kind: "agent", id: "m1", text: "**bold**", items: [], complete: true },
    ];
    connection.change({ state: "connected", markdownVersion: "1.0", entries });
    expect(find<HTMLElement>("[data-kind=agent] strong").textContent).toBe("bold");

    connection.change({ markdownVersion: "9.0" });

    expect(messages()).toEqual([{ kind: "agent", text: "**bold**" }]);
    expect(root.querySelector("[data-kind=agent] strong")).toBeNull();
  });

  it("UI-9, UI-15: the marks of an answer follow its rendered text", () => {
    connection.change({
      state: "lost",
      markdownVersion: "1.0",
      entries: [
        { kind: "agent", id: "m1", text: "- one", items: [], complete: false, interrupted: true },
      ],
    });

    const answer = find<HTMLElement>("[data-kind=agent]");
    expect(answer.lastElementChild?.getAttribute("data-role")).toBe("interrupted");
    expect(entryText(answer)).toBe("one Interrupted");
  });

  it("UI-24: shows a note of the service below the earlier messages", () => {
    connection.change({
      state: "connected",
      entries: [
        { kind: "user", text: "hi" },
        { kind: "notice", notice: "context_lost" },
      ],
    });

    expect(messages()).toEqual([
      { kind: "user", text: "hi" },
      {
        kind: "notice",
        text: "The agent does not remember the messages above.",
      },
    ]);
  });

  it("UI-7: shows an error from the service as a message", () => {
    connection.change({
      state: "connected",
      entries: [{ kind: "error", error: { message: "The agent could not answer" } }],
      canSend: true,
    });

    expect(messages()).toEqual([{ kind: "error", text: "The agent could not answer" }]);
  });

  it("UI-6: sends nothing for a text of only spaces and keeps it in the field", () => {
    connection.change({ state: "connected", canSend: true });

    submit("   ");

    expect(connection.sent).toEqual([]);
    expect(input().value).toBe("   ");
  });

  it("UI-6: removes the spaces at both ends before sending", () => {
    connection.change({ state: "connected", canSend: true });

    submit("  hello  ");

    expect(connection.sent).toEqual(["hello"]);
  });

  it("UI-6: keeps the text in the field when the connection does not take it", () => {
    connection.change({ state: "connected", canSend: true });
    connection.accepts = false;

    submit("hello");

    expect(input().value).toBe("hello");
  });

  it("UI-18: takes several lines in a field the browser does not fill or keep", () => {
    expect(input().tagName).toBe("TEXTAREA");
    expect(input().getAttribute("autocomplete")).toBe("off");
    expect(input().getAttribute("aria-label")).toBe("Message");
  });

  it("UI-18: leaves a plain Enter to the field, which inserts a line break", () => {
    connection.change({ state: "connected", canSend: true });
    input().value = "first line";

    expect(press("Enter")).toBe(false);
    expect(press("Enter", { shiftKey: true })).toBe(false);
    expect(connection.sent).toEqual([]);
  });

  it("UI-18, UI-6: sends the trimmed text with Ctrl+Enter or Cmd+Enter, keeping inner line breaks", () => {
    connection.change({ state: "connected", canSend: true });

    input().value = "  first\n  second  \n";
    expect(press("Enter", { ctrlKey: true })).toBe(true);
    input().value = "third";
    expect(press("Enter", { metaKey: true })).toBe(true);

    expect(connection.sent).toEqual(["first\n  second", "third"]);
    expect(input().value).toBe("");
  });

  it("UI-18, UI-6: sends nothing with Ctrl+Enter when only spaces and line breaks were typed", () => {
    connection.change({ state: "connected", canSend: true });
    input().value = " \n ";

    press("Enter", { ctrlKey: true });

    expect(connection.sent).toEqual([]);
    expect(input().value).toBe(" \n ");
  });

  it("UI-18, UI-2: sends nothing with Ctrl+Enter while the field is disabled", () => {
    connection.change({ state: "connected", canSend: false });
    input().value = "hello";

    expect(press("Enter", { ctrlKey: true })).toBe(false);
    expect(connection.sent).toEqual([]);
  });

  it("UI-18: sends nothing with Ctrl+Enter while an input method is composing", () => {
    connection.change({ state: "connected", canSend: true });
    input().value = "hello";

    expect(press("Enter", { ctrlKey: true, isComposing: true })).toBe(false);
    expect(connection.sent).toEqual([]);
  });

  it("UI-16: shows New chat above the conversation, and it does not load the page again", () => {
    connection.change({ state: "connected", canSend: true });

    const messagesList = find<HTMLElement>("[data-role=messages]");
    expect(newChat().type).toBe("button");
    expect(newChat().textContent).toBe("New chat");
    expect(
      newChat().compareDocumentPosition(messagesList) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();

    newChat().click();

    expect(connection.newChats).toBe(1);
    expect(reloads).toBe(0);
    expect(connection.sent).toEqual([]);
  });

  it("UI-16, UI-18, S-UI-4: shows an empty chat and an empty field during an answer, asking nothing and stopping nothing", () => {
    connection.change({
      state: "connected",
      canSend: false,
      canStop: true,
      entries: [
        { kind: "user", text: "approve: hello" },
        {
          kind: "agent",
          id: "m1",
          text: "",
          complete: false,
          items: [
            {
              kind: "request",
              requestId: "r1",
              toolKind: "execute",
              title: "Run echo hello",
              details: "",
              options: [{ id: "allow", label: "Allow", kind: "allow_once" }],
              state: "open",
            },
          ],
        },
      ],
    });
    input().value = "not sent yet";
    let asked = 0;
    const confirm = window.confirm;
    window.confirm = () => {
      asked++;
      return true;
    };

    try {
      newChat().click();
    } finally {
      window.confirm = confirm;
    }

    expect(connection.newChats).toBe(1);
    expect(reloads).toBe(0);
    expect(asked).toBe(0);
    expect(messages()).toEqual([]);
    expect(input().value).toBe("");
    expect(connection.answers).toEqual([]);
    expect(connection.stops).toBe(0);
  });

  it("UI-18: what is typed stays while the same chat goes on", () => {
    connection.change({ state: "connected", canSend: true });
    input().value = "half a text";

    connection.change({ entries: [{ kind: "user", text: "from the phone" }], canSend: false });
    connection.change({ state: "lost" });

    expect(input().value).toBe("half a text");
  });

  it("UI-16: shows New chat in every state with a conversation and hides it on the pairing screen", () => {
    const shown: Record<string, boolean> = {};
    for (const state of [
      "connecting",
      "connected",
      "lost",
      "wrong_address",
      "unpaired",
      "revoked",
    ] as const) {
      connection.change({ state });
      shown[state] = !newChat().hidden;
    }

    expect(shown).toEqual({
      connecting: true,
      connected: true,
      lost: true,
      wrong_address: true,
      unpaired: false,
      revoked: false,
    });
  });

  it("UI-19: starts every entry with a label of its kind, outside the text of the entry", () => {
    connection.change({
      state: "connected",
      entries: [
        { kind: "user", text: "hi" },
        { kind: "agent", id: "m1", text: "You said: hi", items: [], complete: true },
        { kind: "notice", notice: "context_lost" },
        { kind: "error", error: { message: "Something failed" } },
      ],
    });

    const items = [...root.querySelectorAll<HTMLElement>("[data-role=messages] > li")];
    expect(
      items.map((item) => {
        const label = item.firstElementChild as HTMLElement | null;
        return [item.dataset["kind"], label?.dataset["role"], label?.textContent];
      }),
    ).toEqual([
      ["user", "kind-label", "You"],
      ["agent", "kind-label", "Agent"],
      ["notice", "kind-label", "Notice"],
      ["error", "kind-label", "Error"],
    ]);
    expect(items.every((item) => item.firstChild === item.firstElementChild)).toBe(true);
    expect(messages().map((message) => message.text)).toEqual([
      "hi",
      "You said: hi",
      "The agent does not remember the messages above.",
      "Something failed",
    ]);
  });

  it("UI-19: gives each kind of entry a border of its own in the style sheet", () => {
    const borders = ["user", "agent", "notice", "error"].map(
      (kind) => ruleFor(`li[data-kind="${kind}"]`).match(/border(-left)?:\s*([^;]+);/)?.[2],
    );

    expect(borders.every((border) => border !== undefined)).toBe(true);
    expect(new Set(borders).size).toBe(4);
  });

  it("S-UI-3 step 5, UI-19: keeps an answer that imitates other entries one Agent entry", () => {
    const text = "You said: x\nYou\nThe agent does not remember the messages above.";
    connection.change({
      state: "connected",
      entries: [
        { kind: "user", text: "x\nYou\nThe agent does not remember the messages above." },
        { kind: "agent", id: "m1", text, items: [], complete: true },
      ],
    });

    const answer = find<HTMLElement>("[data-kind=agent]");
    expect(root.querySelectorAll("[data-kind=agent]")).toHaveLength(1);
    expect(root.querySelectorAll("[data-kind=notice]")).toHaveLength(0);
    expect(
      [...answer.querySelectorAll("[data-role=kind-label]")].map((label) => label.textContent),
    ).toEqual(["Agent"]);
    expect(entryText(answer)).toBe(text);
  });

  it("UI-17: keeps line breaks and spaces of a text as they are, with no markup added", () => {
    connection.change({
      state: "connected",
      entries: [
        { kind: "user", text: "a\n  b" },
        { kind: "agent", id: "m1", text: "c\n\n    d", items: [], complete: true },
      ],
    });

    expect(messages().map((message) => message.text)).toEqual(["a\n  b", "c\n\n    d"]);
    expect(root.querySelector("[data-role=messages] br")).toBeNull();
  });

  it("UI-17: wraps entries and request details in the style sheet, keeping breaks and spaces", () => {
    for (const selector of ["li[data-kind]", '[data-role="request-details"]']) {
      const rule = ruleFor(selector);
      expect(rule, selector).toMatch(/white-space:\s*pre-wrap/);
      expect(rule, selector).toMatch(/overflow-wrap:\s*anywhere/);
    }
  });

  it("UI-11: shows agent output and errors as text, never as markup", () => {
    connection.change({
      state: "connected",
      entries: [
        {
          kind: "agent",
          id: "m1",
          text: "<img src=x onerror=alert(1)>",
          items: [],
          complete: true,
        },
        { kind: "error", error: { message: "<b>bold</b>" } },
      ],
      canSend: true,
    });

    expect(messages()).toEqual([
      { kind: "agent", text: "<img src=x onerror=alert(1)>" },
      { kind: "error", text: "<b>bold</b>" },
    ]);
    expect(root.querySelector("img, b")).toBeNull();
  });
});

/** The request of `S-MSG-5`, open unless the test says otherwise. */
function request(update: Partial<RequestItem> = {}): RequestItem {
  return {
    kind: "request",
    requestId: "r1",
    toolId: "t1",
    toolKind: "execute",
    title: "Run echo hello",
    details: "The fake agent asks to run: echo hello",
    options: [
      { id: "allow", label: "Allow", kind: "allow_once" },
      { id: "decline", label: "Decline", kind: "reject_once" },
    ],
    state: "open",
    ...update,
  };
}

/** An answer with these tool calls and requests, under way unless the test says otherwise. */
function answer(
  items: Extract<ConversationEntry, { kind: "agent" }>["items"],
  update: Partial<Extract<ConversationEntry, { kind: "agent" }>> = {},
): ConversationEntry {
  return { kind: "agent", id: "m2", text: "", items, complete: false, ...update };
}

const runningTool = {
  kind: "tool",
  toolId: "t1",
  toolKind: "execute",
  title: "echo hello",
  status: "running",
} as const;

const optionButtons = () => [
  ...root.querySelectorAll<HTMLButtonElement>("[data-role=request] button"),
];
const stopButton = () => find<HTMLButtonElement>("[data-role=stop]");

describe("tool calls, requests and Stop", () => {
  it("S-MSG-5, UI-12, UI-14: shows the tool call as a line and the request with its title, details and buttons", () => {
    connection.change({
      state: "connected",
      entries: [{ kind: "user", text: "approve: hello" }, answer([runningTool, request()])],
    });

    expect(find<HTMLElement>("[data-role=tool]").textContent).toBe("echo hello — running");
    expect(find<HTMLElement>("[data-role=tool]").dataset["status"]).toBe("running");
    expect(find<HTMLElement>("[data-role=request-title]").textContent).toBe("Run echo hello");
    expect(find<HTMLElement>("pre[data-role=request-details]").textContent).toBe(
      "The fake agent asks to run: echo hello",
    );
    expect(
      optionButtons().map((choice) => [choice.textContent, choice.dataset["optionKind"]]),
    ).toEqual([
      ["Allow", "allow_once"],
      ["Decline", "reject_once"],
    ]);
    // The request sits inside its answer.
    expect(find<HTMLElement>("[data-kind=agent] [data-role=request]")).toBeTruthy();
  });

  it("UI-12: the buttons work while input is disabled", () => {
    connection.change({ state: "connected", entries: [answer([request()])], canSend: false });
    expect(input().disabled).toBe(true);

    optionButtons()[0]?.click();

    expect(connection.answers).toEqual([["r1", "allow"]]);
  });

  it("UI-39: a request drawn again as its answer grows goes on with the time of its buttons", () => {
    vi.useFakeTimers();
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, buttonPauseMs: 50, reload: () => {} });
    const show = (text: string) =>
      connection.change({ state: "connected", entries: [answer([request()], { text })] });

    show("a");
    optionButtons()[0]?.click();
    expect(connection.answers).toEqual([]);

    vi.advanceTimersByTime(49);
    show("ab");
    optionButtons()[0]?.click();
    expect(connection.answers).toEqual([]);

    // The new button does not start anew: it works as soon as the pause of the first one is over.
    vi.advanceTimersByTime(1);
    optionButtons()[0]?.click();
    expect(connection.answers).toEqual([["r1", "allow"]]);
  });

  it("UI-39, UI-48: a request that unfolding a block has moved holds its buttons back", async () => {
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, buttonPauseMs: 300, reload: () => {} });
    const code = `\`\`\`\n${"x\n".repeat(30)}\`\`\`\n`;
    connection.change({
      state: "connected",
      markdownVersion: "1.0",
      entries: [{ kind: "user", text: code }, answer([request()])],
    });
    const [button] = optionButtons();
    await vi.waitFor(() => expect(button?.hasAttribute("data-held")).toBe(true));
    await vi.waitFor(() => expect(button?.hasAttribute("data-held")).toBe(false));

    root.querySelector<HTMLElement>('[data-role="code-more"]')?.click();
    if (button) button.getBoundingClientRect = () => ({ top: 300, left: 0 }) as DOMRect;

    await vi.waitFor(() => expect(button?.hasAttribute("data-held")).toBe(true));
    await vi.waitFor(() => expect(button?.hasAttribute("data-held")).toBe(false));
  });

  it("STYLE-4, UI-12: every button of a request carries data-option-kind and no class", () => {
    connection.change({
      entries: [
        answer([
          request({
            options: [
              { id: "a", label: "Once", kind: "allow_once" },
              { id: "b", label: "Always", kind: "allow_always" },
              { id: "c", label: "No", kind: "reject_once" },
              { id: "d", label: "Never", kind: "reject_always" },
            ],
          }),
        ]),
      ],
    });

    expect(optionButtons().map((choice) => choice.dataset["optionKind"])).toEqual([
      "allow_once",
      "allow_always",
      "reject_once",
      "reject_always",
    ]);
    expect(optionButtons().map((choice) => choice.hasAttribute("class"))).toEqual([
      false,
      false,
      false,
      false,
    ]);
  });

  it("STYLE-4, UI-12: the sheet styles allowing buttons apart from declining ones by data-option-kind", () => {
    const allowing = ruleFor('[data-role="request-options"] button[data-option-kind^="allow"]');
    const declining = ruleFor('[data-role="request-options"] button[data-option-kind^="reject"]');

    expect(allowing).toMatch(/background:/);
    expect(declining).toMatch(/background:/);
    expect(allowing).not.toBe(declining);
  });

  it("UI-13: after the choice all buttons are disabled and the chosen one is marked", () => {
    connection.change({
      entries: [answer([request({ state: "chosen", chosenOptionId: "allow" })])],
    });

    expect(optionButtons().map((choice) => choice.disabled)).toEqual([true, true]);
    expect(optionButtons().map((choice) => choice.hasAttribute("data-chosen"))).toEqual([
      true,
      false,
    ]);
    expect(optionButtons()[0]?.getAttribute("aria-pressed")).toBe("true");
  });

  it("UI-13: a request closed otherwise has all buttons disabled and none marked", () => {
    connection.change({ entries: [answer([request({ state: "closed" })])] });

    expect(optionButtons().map((choice) => choice.disabled)).toEqual([true, true]);
    expect(root.querySelector("[data-chosen]")).toBeNull();
    expect(find<HTMLElement>("[data-role=request]").dataset["state"]).toBe("closed");
  });

  it("UI-12: shows no details block for empty details, but still their size", () => {
    connection.change({ entries: [answer([request({ details: "" })])] });

    expect(root.querySelector("[data-role=request-details]")).toBeNull();
    expect(find<HTMLElement>("[data-role=request-size]").textContent).toBe(
      "Details: 1 line, 0 characters",
    );
  });

  it("S-UI-5, UI-12: shows the size first, then the title, the details with a mark, then the buttons", () => {
    const details = `The fake agent asks to run: echo ls${"\n".repeat(101)}rm -rf ~`;
    connection.change({ entries: [answer([request({ title: "Run echo ls", details })])] });

    const box = find<HTMLElement>("[data-role=request]");
    expect([...box.children].map((child) => (child as HTMLElement).dataset["role"])).toEqual([
      "request-size",
      "request-title",
      "request-details",
      "request-options",
    ]);
    expect(find<HTMLElement>("[data-role=request-size]").textContent).toBe(
      "Details: 102 lines, 144 characters",
    );
    const shown = find<HTMLElement>("[data-role=request-details]");
    expect([...shown.childNodes].map((node) => node.textContent)).toEqual([
      "The fake agent asks to run: echo ls",
      "\u23ce \u00d7101",
      "rm -rf ~",
    ]);
    expect((shown.childNodes[1] as HTMLElement).dataset["role"]).toBe("collapsed");
  });

  it("UI-12: shows a run of blanks as a mark element", () => {
    connection.change({ entries: [answer([request({ details: `a${" ".repeat(200)}b` })])] });

    const mark = find<HTMLElement>("[data-role=request-details] [data-role=collapsed]");
    expect(mark.textContent).toBe("\u2420 \u00d7200");
  });

  it("UI-12: keeps the signs of marks sent by the agent as text", () => {
    connection.change({
      entries: [
        answer([request({ title: "\u27e8RLO\u27e9", details: "\u23ce \u00d75\nDetails: 1 line" })]),
      ],
    });

    expect(root.querySelector("[data-role=collapsed], [data-role=direction]")).toBeNull();
    expect(find<HTMLElement>("[data-role=request-details]").textContent).toBe(
      "\u23ce \u00d75\nDetails: 1 line",
    );
    expect(root.querySelectorAll("[data-role=request-size]")).toHaveLength(1);
  });

  it("UI-12: shows a direction character in the title and the details as a mark, not applied", () => {
    connection.change({
      entries: [answer([request({ title: "Run \u202eabc", details: "x\u2066y" })])],
    });

    const title = find<HTMLElement>("[data-role=request-title]");
    expect(title.textContent).toBe("Run \u27e8RLO\u27e9abc");
    expect(find<HTMLElement>("[data-role=request-title] [data-role=direction]").textContent).toBe(
      "\u27e8RLO\u27e9",
    );
    expect(root.querySelector("[data-role=request]")?.textContent).not.toMatch(
      /[\u202a-\u202e\u2066-\u2069]/,
    );
    expect(find<HTMLElement>("[data-role=request-details] [data-role=direction]").textContent).toBe(
      "\u27e8LRI\u27e9",
    );
  });

  it("UI-12, MSG-16: shows the line about the cut at the end as a mark and the size of what is shown", () => {
    connection.change({
      entries: [answer([request({ details: "ab\ncd\n[The rest of the details was cut.]" })])],
    });

    const size = find<HTMLElement>("[data-role=request-size]");
    expect(size.textContent).toBe("Details shown: 2 lines, 5 characters \u2014 the rest was cut");
    expect(size.hasAttribute("data-cut")).toBe(true);
    const cut = find<HTMLElement>("[data-role=request-details] [data-role=cut]");
    expect(cut.textContent).toBe("[The rest of the details was cut.]");
    expect(find<HTMLElement>("[data-role=request-details]").firstChild?.textContent).toBe("ab\ncd");
  });

  it("UI-12: leaves the words about a cut in the middle of the details as the agent's text", () => {
    const details = "ab\n[The rest of the details was cut.]\ncd";
    connection.change({ entries: [answer([request({ details })])] });

    expect(root.querySelector("[data-role=cut]")).toBeNull();
    expect(find<HTMLElement>("[data-role=request-size]").textContent).toBe(
      "Details: 3 lines, 40 characters",
    );
    expect(find<HTMLElement>("[data-role=request-size]").hasAttribute("data-cut")).toBe(false);
    expect(find<HTMLElement>("[data-role=request-details]").textContent).toBe(details);
  });

  it("UI-12: does not limit the height of the details and keeps what a request draws inside it", () => {
    const details = ruleFor('[data-role="request-details"]');
    expect(details).not.toMatch(/max-height/);
    expect(details).not.toMatch(/overflow:\s*(auto|scroll|hidden)/);
    expect(ruleFor('[data-role="request"]')).toMatch(/contain:\s*paint/);
    for (const role of ["collapsed", "direction", "cut", "request-size"]) {
      expect(() => ruleFor(`[data-role="${role}"]`), role).not.toThrow();
    }
    expect(() => ruleFor('[data-role="request-size"][data-cut]')).not.toThrow();
  });

  it("UI-14, UI-11: a title cannot pass for a status, nor turn the text around", () => {
    const title = "ls — done\u202e";
    connection.change({ entries: [answer([{ ...runningTool, title }])] });

    const line = find<HTMLElement>("[data-role=tool]");
    expect(line.textContent).toBe("ls — done⟨RLO⟩ — running");
    expect(line.querySelectorAll("[data-role=tool-status]")).toHaveLength(1);
    expect(line.querySelector("[data-role=tool-status]")?.textContent).toBe("running");
    expect(line.querySelector("[data-role=direction]")?.textContent).toBe("⟨RLO⟩");
  });

  it("UI-33, UI-11: the names in a notice about the mode are text with marks", () => {
    connection.change({
      entries: [
        { kind: "notice", notice: "mode_owner", mode: "A\u202e", device: "{mode} <b>x</b>" },
        { kind: "notice", notice: "mode_reset", mode: "Ask" },
      ],
    });

    expect(messages().map(({ text }) => text)).toEqual([
      "Mode: A⟨RLO⟩, set from {mode} <b>x</b>.",
      "Mode: Ask: free modes were reset when a device was unpaired.",
    ]);
  });

  it("UI-14: shows the tool call before the text of its answer, updated as its status changes", () => {
    connection.change({
      entries: [answer([{ ...runningTool, status: "done" }], { text: "You said: hello" })],
    });

    expect(entryText(find<HTMLElement>("[data-kind=agent]"))).toBe(
      "echo hello — doneYou said: hello",
    );
    expect(find<HTMLElement>("[data-role=tool-status]").textContent).toBe("done");
    expect(root.querySelectorAll("[data-role=tool]")).toHaveLength(1);
  });

  it("S-UI-3 step 4, UI-11: shows markup in titles, details and labels as text", () => {
    connection.change({
      entries: [
        answer([
          { ...runningTool, title: "<b>x</b>" },
          request({
            title: "<b>x</b>",
            details: "<img src=x onerror=alert(1)>",
            options: [{ id: "allow", label: "<i>Allow</i>", kind: "allow_once" }],
          }),
        ]),
      ],
    });

    expect(find<HTMLElement>("[data-role=tool]").textContent).toBe("<b>x</b> — running");
    expect(find<HTMLElement>("[data-role=request-title]").textContent).toBe("<b>x</b>");
    expect(find<HTMLElement>("[data-role=request-details]").textContent).toBe(
      "<img src=x onerror=alert(1)>",
    );
    expect(optionButtons()[0]?.textContent).toBe("<i>Allow</i>");
    expect(root.querySelector("b, i, img")).toBeNull();
  });

  it("UI-15: shows Stop only while the connection says the answer can be stopped, and sends turn.stop", () => {
    connection.change({ state: "connected", canSend: true, canStop: false });
    expect(stopButton().hidden).toBe(true);

    connection.change({ canSend: false, canStop: true });
    expect(stopButton().hidden).toBe(false);
    expect(stopButton().type).toBe("button");

    stopButton().click();
    expect(connection.stops).toBe(1);
    expect(connection.sent).toEqual([]);

    connection.change({ canSend: true, canStop: false });
    expect(stopButton().hidden).toBe(true);
  });

  it("UI-15: Stop takes the place of Send, and only one of them is there", () => {
    connection.change({ state: "connected", canSend: true, canStop: false });
    expect([button().hidden, stopButton().hidden]).toEqual([false, true]);
    connection.change({ canSend: false, canStop: true });
    expect([button().hidden, stopButton().hidden]).toEqual([true, false]);
    // An agent that cannot be stopped leaves Send there, disabled.
    connection.change({ canSend: false, canStop: false });
    expect([button().hidden, button().disabled, stopButton().hidden]).toEqual([false, true, true]);
  });

  it("UIPKG-9: Send and Stop are pictures with a name for a screen reader and a tooltip", () => {
    for (const [element, name] of [
      [button(), "Send"],
      [stopButton(), "Stop"],
    ] as const) {
      expect(element.querySelector("svg")?.getAttribute("aria-hidden")).toBe("true");
      expect(element.getAttribute("aria-label")).toBe(name);
      expect(element.title).toBe(name);
    }
  });

  it("UI-42: the field says that the agent is answering, and nothing when there is another reason", () => {
    connection.change({ state: "connected", canSend: false, entries: [] });
    expect(input().placeholder).toBe("");
    connection.change({ entries: [{ kind: "user", text: "hello" }] });
    expect(input().placeholder).toBe("The agent is answering…");
    connection.change({ entries: [{ kind: "user", text: "hello" }, answer([])] });
    expect(input().placeholder).toBe("The agent is answering…");
    connection.change({ state: "lost" });
    expect(input().placeholder).toBe("");
    connection.change({ state: "connected", canSend: true });
    expect(input().placeholder).toBe("");
  });

  it("UIPKG-9, UI-40, UI-52: default has New chat with the list, the title with the state, a request to confirm above the conversation, and the field at the bottom", () => {
    connection.change({ state: "connected" });
    const shown = (slot: string) =>
      [...root.querySelectorAll<HTMLElement>(`[data-slot=${slot}] [data-widget]`)]
        .filter((widget) => !widget.closest("[hidden]"))
        .map((widget) => widget.dataset["widget"]);
    expect(["head", "side", "main", "foot"].map(shown)).toEqual([
      ["chat-name", "status"],
      ["new-chat", "chat-list"],
      ["pairing-request", "conversation"],
      ["mode", "composer"],
    ]);
    connection.change({ state: "unpaired" });
    expect(shown("head")).toEqual(["title", "status"]);
    expect(shown("main")).toEqual(["pairing"]);
  });

  it("UIPKG-9: the field grows with its text between two tokens, with its button inside", () => {
    const rule = ruleFor('[data-role="chat"] textarea');
    expect(rule).toContain("field-sizing: content");
    expect(rule).toMatch(/min-height:[^;]*--cd-field-lines-min/);
    expect(rule).toMatch(/max-height:[^;]*--cd-field-lines-max/);
    expect(ruleFor('[data-role="chat"] > *')).toContain("grid-area: 1 / 1");
  });

  it("S-MSG-7, UI-15: marks a stopped answer as Stopped, not as arriving", () => {
    connection.change({
      state: "connected",
      entries: [
        answer([{ ...runningTool, status: "declined" }, request({ state: "closed" })], {
          complete: true,
          stopped: true,
        }),
      ],
      canSend: true,
    });

    const stopped = find<HTMLElement>("[data-kind=agent]");
    expect(stopped.hasAttribute("data-stopped")).toBe(true);
    expect(stopped.hasAttribute("data-pending")).toBe(false);
    expect(stopped.querySelector("[data-role=stopped]")?.textContent).toBe("Stopped");
    expect(input().disabled).toBe(false);
  });

  it("S-MSG-8: shows a tool call declined without asking, with no request", () => {
    connection.change({
      entries: [
        answer([{ ...runningTool, title: "curl example.com", status: "declined" }], {
          text: "Declined: curl example.com",
          complete: true,
        }),
      ],
    });

    expect(find<HTMLElement>("[data-role=tool]").textContent).toBe("curl example.com — declined");
    expect(root.querySelector("[data-role=request]")).toBeNull();
  });
});

describe("pairing screen", () => {
  it("SCREEN-1: is shown instead of the chat while the device is not paired", () => {
    expect(pairingForm().hidden).toBe(true);
    expect(chatForm().hidden).toBe(false);

    connection.change({ state: "unpaired" });

    expect(pairingForm().hidden).toBe(false);
    expect(chatForm().hidden).toBe(true);
    expect(codeField().inputMode).toBe("numeric");
    expect(codeField().placeholder).toBe("6-digit code");
    expect(pairButton().textContent).toBe("Pair this device");
    expect(pairingError().textContent).toBe("");
  });

  it("UI-8: is shown after the device was unpaired, saying so", () => {
    connection.change({ state: "revoked" });

    expect(pairingForm().hidden).toBe(false);
    expect(chatForm().hidden).toBe(true);
    expect(status().textContent).toBe("This device was unpaired");
  });

  it("SCREEN-2, SCREEN-3: fills the code from a pairing link and removes it from the address, sending nothing", () => {
    // The owner opens the link from `crawdad pair`, with a path and a query to keep.
    history.replaceState(null, "", "/chat?x=1#pair=123456");
    const entries = history.length;
    mount();
    connection.change({ state: "unpaired" });

    // The code is in the field, the fragment is gone, the rest of the address stays.
    expect(codeField().value).toBe("123456");
    expect(location.hash).toBe("");
    expect(location.pathname).toBe("/chat");
    expect(location.search).toBe("?x=1");
    // The address is replaced, not pushed: Back does not bring the code back.
    expect(history.length).toBe(entries);

    // Nothing goes to the service until the owner presses the button.
    expect(pairing.codes).toEqual([]);
  });

  it("SCREEN-2: leaves the address alone when it is not a pairing link", () => {
    history.replaceState(null, "", "/chat#section");
    mount();

    expect(codeField().value).toBe("");
    expect(location.hash).toBe("#section");
  });

  it("SCREEN-3, SCREEN-4, S-UIPKG-2: pairs on the button, then loads the page again", async () => {
    history.replaceState(null, "", "/#pair=123456");
    mount();
    connection.change({ state: "unpaired" });

    // The owner presses the button: the code goes to the service once, the button waits.
    pairButton().click();
    expect(pairing.codes).toEqual(["123456"]);
    expect(pairButton().disabled).toBe(true);

    // The service accepts it: the page loads again, now with the key, so it takes the owner's UI
    // package and connects as a paired device; it does not connect from the old page.
    await pairing.respond(204);
    expect(reloads).toBe(1);
    expect(connection.started).toBe(0);
    expect(pairingError().textContent).toBe("");
  });

  it("SCREEN-4: says the code is invalid or expired on 401 and lets the owner try again", async () => {
    connection.change({ state: "unpaired" });
    codeField().value = "000000";

    pairButton().click();
    await pairing.respond(401);

    expect(pairingError().textContent).toBe("Invalid or expired code");
    expect(connection.started).toBe(0);
    expect(pairButton().disabled).toBe(false);
    expect(codeField().value).toBe("000000");
  });

  it("SCREEN-5: says when the service refuses or cannot be reached", async () => {
    connection.change({ state: "unpaired" });
    codeField().value = "123456";

    pairButton().click();
    await pairing.respond(403);
    expect(pairingError().textContent).toBe("Pairing was refused by the service");

    pairButton().click();
    await pairing.goOffline();
    expect(pairingError().textContent).toBe("Could not reach the service");
    expect(connection.started).toBe(0);
  });

  it("SCREEN-6: sends a new check value of four capital letters with each press", async () => {
    connection.change({ state: "unpaired" });
    codeField().value = "123456";

    pairButton().click();
    await pairing.respond(401);
    pairButton().click();
    await pairing.respond(401);

    expect(pairing.checks).toHaveLength(2);
    expect(pairing.checks[0]).toMatch(/^[A-Z]{4}$/);
    expect(pairing.checks[1]).toMatch(/^[A-Z]{4}$/);
    expect(pairing.checks[1]).not.toBe(pairing.checks[0]);
  });

  it("SCREEN-7: shows the check value and what it waits for when no answer comes within a second", async () => {
    vi.useFakeTimers();
    try {
      connection.change({ state: "unpaired" });
      codeField().value = "123456";

      pairButton().click();
      await vi.advanceTimersByTimeAsync(999);
      expect(pairingWait().hidden).toBe(true);
      await vi.advanceTimersByTimeAsync(1);

      const check = pairing.checks[0] ?? "";
      expect(pairingWait().hidden).toBe(false);
      expect(find("[data-role=pairing-wait] [data-role=pairing-check]").textContent).toBe(check);
      expect(pairingWait().textContent).toContain("paired device");
      expect(pairingWait().textContent).toContain("five minutes");
      // No countdown: nothing on the screen changes as time goes by, and the code is not sent again.
      const shown = pairingWait().textContent;
      await vi.advanceTimersByTimeAsync(60_000);
      expect(pairingWait().textContent).toBe(shown);
      expect(pairing.codes).toEqual(["123456"]);
      expect(codeField().hidden).toBe(true);

      pairing.answerNow(204);
      await vi.advanceTimersByTimeAsync(0);
      expect(reloads).toBe(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it("SCREEN-7: shows no waiting screen when the answer comes within a second", async () => {
    vi.useFakeTimers();
    try {
      connection.change({ state: "unpaired" });
      codeField().value = "123456";

      pairButton().click();
      await vi.advanceTimersByTimeAsync(500);
      pairing.answerNow(401);
      await vi.advanceTimersByTimeAsync(5_000);

      expect(pairingWait().hidden).toBe(true);
      expect(pairingError().textContent).toBe("Invalid or expired code");
    } finally {
      vi.useRealTimers();
    }
  });

  it.each([
    ["declined", "Pairing was declined on a paired device"],
    ["not_confirmed", "Pairing was not confirmed in time"],
  ])(
    "SCREEN-8: after the wait says what 403 %s means and keeps the screen",
    async (error, text) => {
      vi.useFakeTimers();
      try {
        connection.change({ state: "unpaired" });
        codeField().value = "123456";
        pairButton().click();
        await vi.advanceTimersByTimeAsync(1_000);

        pairing.answerNow(403, error);
        await vi.advanceTimersByTimeAsync(0);

        expect(pairingWait().hidden).toBe(true);
        expect(codeField().hidden).toBe(false);
        expect(pairingError().textContent).toBe(text);
        expect(pairButton().disabled).toBe(false);
        expect(pairing.codes).toEqual(["123456"]);
        expect(reloads).toBe(0);
      } finally {
        vi.useRealTimers();
      }
    },
  );

  it("SCREEN-3: asks for the code instead of sending an empty one", () => {
    connection.change({ state: "unpaired" });
    codeField().value = "  ";

    pairButton().click();

    expect(pairing.codes).toEqual([]);
    expect(pairingError().textContent).toBe("Enter the 6-digit code");
  });
});
