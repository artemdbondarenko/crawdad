import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  textsOf,
  type Conversation,
  type Mode,
  type Texts,
} from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const ASK: Mode = {
  id: "ask",
  label: "Ask",
  description: "Asks before anything else.",
  unasked: ["read_command"],
  decides: "owner",
  bounded_by: "os_sandbox",
  safe: true,
  hides_paths: true,
  available: true,
};
const SANDBOX: Mode = {
  ...ASK,
  id: "sandbox",
  label: "Sandbox",
  description: "Runs commands in a sandbox.",
  unasked: ["read_command", "change_command"],
  safe: false,
  hides_paths: true,
};
const FULL: Mode = {
  ...SANDBOX,
  id: "full",
  label: "Full",
  available: false,
  unavailable_because: "home_folder",
};

/** Plays the connection and records what the page asks of it. */
class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: false,
    mode: { modes: [ASK, SANDBOX, FULL], current: ASK, newChat: ASK },
  };
  readonly set: string[] = [];
  readonly setForNew: string[] = [];
  readonly answers: Array<[string, string]> = [];
  private readonly listeners = new Set<(conversation: Conversation) => void>();

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  send(): boolean {
    return true;
  }
  answerPairing(): boolean {
    return true;
  }

  start(): void {}
  stop(): boolean {
    return true;
  }
  answer(requestId: string, optionId: string): boolean {
    this.answers.push([requestId, optionId]);
    return true;
  }
  setMode(modeId: string): boolean {
    this.set.push(modeId);
    return true;
  }
  setNewChatMode(modeId: string): boolean {
    this.setForNew.push(modeId);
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
    return true;
  }
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of this.listeners) listener(this.conversation);
  }
}

let root: HTMLElement;
let connection: FakeConnection;

beforeEach(() => {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  mountPage(root, BUILTIN_LAYOUT, { connection, buttonPauseMs: 0, reload: () => {} });
});
afterEach(() => root.remove());

function role<T extends HTMLElement = HTMLElement>(name: string, within: Element = root): T {
  const element = within.querySelector<T>(`[data-role="${name}"]`);
  if (!element) throw new Error(`No ${name}`);
  return element;
}
const has = (name: string): boolean => root.querySelector(`[data-role="${name}"]`) !== null;
const item = (id: string): HTMLElement => {
  const element = root.querySelector<HTMLElement>(`[data-mode="${id}"]`);
  if (!element) throw new Error(`No mode ${id}`);
  return element;
};
const choose = (id: string): void => role("mode-choice", item(id)).click();

describe("the mode widget", () => {
  it("UI-27: shows the mode of the chat right under the message field", () => {
    expect(role("mode-label").textContent).toBe("Ask");
    expect(role("mode-label").dataset["free"]).toBeUndefined();
    expect(root.querySelector("cd-mode")?.previousElementSibling?.tagName).toBe("CD-COMPOSER");

    connection.change({ mode: { modes: [ASK, SANDBOX], current: SANDBOX, newChat: ASK } });
    expect(role("mode-label").textContent).toBe("Sandbox");
    expect(role("mode-label").dataset["free"]).toBe("");
  });

  it("UI-27, UI-32: in an empty chat the list is the one of new chats", () => {
    connection.change({
      mode: { modes: [ASK, SANDBOX], current: ASK, newChat: ASK, empty: true },
    });
    role("mode-change").click();
    expect(role("new-chat-mode-line").textContent).toContain("New chats with this agent");
    expect(has("new-chat-mode-change")).toBe(false);

    choose("sandbox");
    role("mode-confirm-yes").click();

    expect(connection.setForNew).toEqual(["sandbox"]);
    expect(connection.set).toEqual([]);
    expect(has("mode-list")).toBe(false);
  });

  it("UI-27: the open list and a question in it do not follow the owner to another chat", () => {
    role("mode-change").click();
    choose("sandbox");
    expect(has("mode-confirm")).toBe(true);

    connection.change({
      visit: 1,
      mode: { modes: [ASK, SANDBOX], current: ASK, newChat: ASK, empty: true },
    });
    expect(has("mode-list")).toBe(false);
    role("mode-change").click();
    expect(has("mode-confirm")).toBe(false);
  });

  it("UI-27: shows nothing until the service has told the modes", () => {
    const { visit, state, entries, canSend, canStop } = connection.conversation;
    connection.conversation = { visit, state, entries, canSend, canStop };
    connection.change({});
    expect(role("mode").hidden).toBe(true);
  });

  it("UI-28: lists the modes in their order with what each allows", () => {
    expect(has("mode-list")).toBe(false);
    role("mode-change").click();

    expect(
      [...role("mode-list").children].map((li) => (li as HTMLElement).dataset["mode"]),
    ).toEqual(["ask", "sandbox", "full"]);
    expect(role("mode-choice", item("ask")).textContent).toBe(
      "AskOnly reading goes without asking.",
    );
    expect(role("mode-brief", item("sandbox")).textContent).toBe("Runs commands without asking.");
    expect(role("mode-choice", item("ask")).getAttribute("aria-current")).toBe("true");

    role("mode-change").click();
    expect(has("mode-list")).toBe(false);
  });

  it("UI-28: the details of a mode are unfolded without choosing it", () => {
    role("mode-change").click();
    expect(has("mode-details")).toBe(false);
    expect(role("mode-more", item("sandbox")).getAttribute("aria-label")).toBe(
      "Details of Sandbox",
    );

    role("mode-more", item("sandbox")).click();
    expect(role("mode-more", item("sandbox")).getAttribute("aria-expanded")).toBe("true");
    expect(role("mode-description", item("sandbox")).textContent).toBe(
      "Runs commands in a sandbox.",
    );
    expect(role("mode-properties", item("sandbox")).textContent).toContain(
      "commands that change something",
    );
    expect(item("ask").querySelector("[data-role=mode-details]")).toBeNull();
    expect(connection.set).toEqual([]);

    role("mode-more", item("sandbox")).click();
    expect(has("mode-details")).toBe(false);
  });

  it("UI-28: Escape, a press outside and the focus going elsewhere close the pop-up", () => {
    const input = root.querySelector("textarea");
    const ways: Array<() => void> = [
      () =>
        role("mode-change").dispatchEvent(
          new KeyboardEvent("keydown", { key: "Escape", bubbles: true }),
        ),
      () => root.dispatchEvent(new Event("pointerdown", { bubbles: true })),
      () => input?.focus(),
    ];
    for (const leave of ways) {
      for (const warned of [false, true]) {
        role("mode-change").click();
        if (warned) choose("sandbox");
        role("mode-popup").dispatchEvent(new Event("pointerdown", { bubbles: true }));
        expect(role("mode-popup").hidden).toBe(false);
        leave();
        expect(role("mode-popup").hidden).toBe(true);
        expect(has("mode-list") || has("mode-confirm")).toBe(false);
        input?.blur();
      }
    }
    expect(connection.set).toEqual([]);
  });

  it("UI-28, UI-39: the focus stays in the pop-up, and never goes to the button that allows", () => {
    const focus = (): string | undefined =>
      (document.activeElement as HTMLElement | null)?.dataset["role"];
    role("mode-change").focus();
    role("mode-change").click();
    expect(focus()).toBe("mode-change");
    role("mode-more", item("sandbox")).focus();
    role("mode-more", item("sandbox")).click();
    expect(document.activeElement).toBe(role("mode-more", item("sandbox")));

    role("mode-choice", item("sandbox")).focus();
    choose("sandbox");
    expect(focus()).toBe("mode-confirm");
    role("mode-confirm-yes").focus();
    connection.change({
      mode: { modes: [ASK, SANDBOX], current: ASK, answering: ASK, newChat: ASK },
    });
    expect(focus()).toBe("mode-confirm");

    role("mode-confirm-no").click();
    expect(document.activeElement).toBe(role("mode-choice", item("sandbox")));
    document.activeElement?.dispatchEvent(
      new KeyboardEvent("keydown", { key: "Escape", bubbles: true }),
    );
    expect(focus()).toBe("mode-change");
  });

  it("UI-28: a mode that is not available is disabled and says why", () => {
    role("mode-change").click();

    expect(role<HTMLButtonElement>("mode-choice", item("full")).disabled).toBe(true);
    expect(role("mode-unavailable", item("full")).textContent).toContain("home folder");
    expect(item("ask").querySelector("[data-role=mode-unavailable]")).toBeNull();
  });

  it("UI-55: a mode that does not hide the device keys says so next to it", () => {
    expect(has("mode-keys")).toBe(false);

    const open: Mode = { ...ASK, hides_paths: false };
    connection.change({ mode: { modes: [open, SANDBOX], current: open, newChat: open } });

    expect(role("mode-keys").textContent).toBe(
      "This agent can read the device keys of browsers on this computer.",
    );
  });

  it("UI-28: the one mode of an agent without modes cannot be changed", () => {
    const only: Mode = { ...ASK, unasked: null, decides: null, bounded_by: null, safe: false };
    connection.change({ mode: { modes: [only], current: only, newChat: only } });

    role("mode-change").click();
    expect(has("mode-choice") || has("new-chat-mode-line")).toBe(false);
    expect(role("mode-properties").textContent).toBe("The agent may do anything without asking.");
  });

  it("UI-29: a free mode is sent only once the owner confirms the warning", () => {
    role("mode-change").click();
    choose("sandbox");
    expect(connection.set).toEqual([]);
    expect(role("mode-warnings").children).toHaveLength(3);

    role("mode-confirm-no").click();
    expect(has("mode-confirm")).toBe(false);
    expect(connection.set).toEqual([]);

    choose("sandbox");
    role("mode-confirm-yes").click();
    expect(connection.set).toEqual(["sandbox"]);
    expect(has("mode-list")).toBe(false);
  });

  it("UI-29: the warning takes the place of the list, and Cancel brings the list back", () => {
    role("mode-change").click();
    choose("sandbox");
    expect(has("mode-list")).toBe(false);
    expect(role("mode-confirm").closest("[data-role=mode-popup]")).not.toBeNull();

    role("mode-confirm-no").click();
    expect(has("mode-list")).toBe(true);
    expect(connection.set).toEqual([]);
  });

  it("UI-29, UI-30: going back to a free mode during an answer asks again", () => {
    connection.change({
      mode: { modes: [ASK, SANDBOX], current: ASK, answering: SANDBOX, newChat: ASK },
    });
    role("mode-change").click();
    choose("sandbox");
    expect(has("mode-confirm")).toBe(true);
    expect(connection.set).toEqual([]);
  });

  it("UI-29: a safe mode needs no confirmation", () => {
    connection.change({ mode: { modes: [ASK, SANDBOX], current: SANDBOX, newChat: ASK } });
    role("mode-change").click();
    choose("ask");

    expect(connection.set).toEqual(["ask"]);
    expect(has("mode-confirm")).toBe(false);
  });

  it("UI-28: choosing the mode the chat is in closes the list and sends nothing", () => {
    role("mode-change").click();
    choose("ask");

    expect(connection.set).toEqual([]);
    expect(has("mode-list")).toBe(false);
  });

  it("UI-30: tells the mode of the answer under way and of the next message", () => {
    connection.change({
      mode: { modes: [ASK, SANDBOX], current: SANDBOX, answering: ASK, newChat: ASK },
    });
    expect(role("mode-next").textContent).toBe("Now: Ask. From the next message: Sandbox.");

    connection.change({ mode: { modes: [ASK, SANDBOX], current: SANDBOX, newChat: ASK } });
    expect(has("mode-next")).toBe(false);
  });

  it("UI-28: the list keeps its elements while an answer grows, and closes when the connection is lost", () => {
    role("mode-change").click();
    const list = role("mode-list");
    connection.change({ entries: [{ kind: "user", text: "hi" }] });
    expect(role("mode-list")).toBe(list);

    connection.change({ state: "lost" });
    expect(has("mode-list")).toBe(false);
    expect(role<HTMLButtonElement>("mode-change").disabled).toBe(true);
  });

  it("UI-11: labels and descriptions are text", () => {
    const markup = { ...ASK, label: "<b>A</b>", description: "<img src=x>" };
    connection.change({ mode: { modes: [markup, SANDBOX], current: markup, newChat: markup } });
    role("mode-change").click();
    expect(role("mode").querySelector("b, img")).toBeNull();
    expect(role("mode-label").textContent).toBe("<b>A</b>");
  });
});

describe("the mode of new chats", () => {
  const openNewChats = (): void => {
    role("mode-change").click();
    role("new-chat-mode-change").click();
  };

  it("UI-32: stands in the open list and says what it holds for", () => {
    expect(has("new-chat-mode-line")).toBe(false);
    connection.change({ mode: { modes: [ASK, SANDBOX], current: ASK, newChat: SANDBOX } });
    role("mode-change").click();

    expect(role("new-chat-mode-line").textContent).toBe(
      "New chats with this agent in this folder: Sandbox Change",
    );
    expect(role("new-chat-mode-label").dataset["free"]).toBe("");
    expect(role("mode-choice", item("ask")).getAttribute("aria-current")).toBe("true");

    role("new-chat-mode-change").click();
    expect(role("mode-choice", item("sandbox")).getAttribute("aria-current")).toBe("true");
    expect(role("mode-choice", item("ask")).hasAttribute("aria-current")).toBe(false);
  });

  it("UI-32: a free mode is sent only once the owner confirms, and the chat is left alone", () => {
    openNewChats();
    choose("sandbox");
    expect(connection.setForNew).toEqual([]);
    expect(role("mode-confirm-title").textContent).toBe("Start new chats in Sandbox?");
    expect(role("mode-warnings").children).toHaveLength(3);

    role("mode-confirm-yes").click();
    expect(connection.setForNew).toEqual(["sandbox"]);
    expect(connection.set).toEqual([]);
    // Back at the list of the chat, where the line tells what is set.
    expect(role("new-chat-mode-change").textContent).toBe("Change");
    expect(has("mode-confirm")).toBe(false);
  });

  it("UI-32: going from one list to the other drops a choice that was not confirmed", () => {
    role("mode-change").click();
    choose("sandbox");
    role("mode-confirm-no").click();
    role("new-chat-mode-change").click();
    expect(has("mode-confirm")).toBe(false);

    choose("sandbox");
    role("mode-confirm-no").click();
    role("new-chat-mode-change").click();
    expect(has("mode-confirm")).toBe(false);
    expect(connection.set).toEqual([]);
    expect(connection.setForNew).toEqual([]);
  });

  it("UI-32: choosing the mode that is set already sends nothing", () => {
    connection.change({ mode: { modes: [ASK, SANDBOX], current: SANDBOX, newChat: ASK } });
    openNewChats();
    choose("ask");
    expect(connection.setForNew).toEqual([]);
    expect(role("new-chat-mode-change").textContent).toBe("Change");
  });
});

describe("an option of a request that changes the mode", () => {
  const ask = (modeId: string): void => {
    connection.change({
      entries: [
        {
          kind: "agent",
          id: "m1",
          text: "",
          complete: false,
          items: [
            {
              kind: "request",
              requestId: "r1",
              toolKind: "other",
              title: "Go on",
              details: "",
              state: "open",
              options: [
                { id: "go", label: "Go on", kind: "allow_once", mode_id: modeId },
                { id: "keep", label: "Keep", kind: "reject_once" },
              ],
            },
          ],
        },
      ],
    });
  };
  const press = (id: string): void =>
    root.querySelector<HTMLButtonElement>(`[data-option="${id}"]`)?.click();

  it("UI-31: shows the mode and asks before it sends a free one", () => {
    ask("sandbox");
    expect(role("option-mode").textContent).toContain("Mode: Sandbox");
    expect(role("option-mode").textContent).toContain("commands that change something");

    press("go");
    expect(connection.answers).toEqual([]);
    role("mode-confirm-no").click();
    expect(has("mode-confirm")).toBe(false);

    press("go");
    role("mode-confirm-yes").click();
    expect(connection.answers).toEqual([["r1", "go"]]);
  });

  it("UI-31: a safe mode and an option without a mode are sent at once", () => {
    ask("ask");
    press("go");
    press("keep");
    expect(connection.answers).toEqual([
      ["r1", "go"],
      ["r1", "keep"],
    ]);
  });

  it("UI-31: an option of a mode the client was not told of is never sent", () => {
    ask("unheard-of");
    press("go");
    expect(connection.answers).toEqual([]);
  });
});

describe("the words about the modes in another language", () => {
  const evil: Mode = { ...SANDBOX, label: "a\u202eb", description: "c\u202ed" };
  const change = (current: Mode): void =>
    connection.change({
      mode: { modes: [ASK, evil], current, newChat: ASK, answering: evil },
    });
  const again = (texts: Texts): void => {
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, texts, buttonPauseMs: 0, reload: () => {} });
  };

  it("LANG-1, LANG-14: every word is from the table, and each phrase is one", () => {
    const none = { label: "", description: "" };
    const modes: Mode[] = [
      { ...ASK, ...none, id: "a", unasked: [], hides_paths: false },
      { ...ASK, ...none, id: "b", unasked: null, available: false },
      { ...SANDBOX, ...none, id: "c", bounded_by: "none" },
      ...(["data_directory", "home_folder", "keys_unprotected"] as const).map((why): Mode => ({
        ...ASK,
        ...none,
        id: why,
        unasked: ["edit", "read_command", "change_command", "outside"],
        available: false,
        unavailable_because: why,
      })),
    ];
    const [current = ASK] = modes;
    again(bracketedTexts());
    connection.change({ mode: { modes, current, newChat: current, answering: current } });
    role("mode-change").click();
    const rest = (): string | undefined =>
      role("mode")
        .textContent?.replace(/⟦[^⟦⟧]*⟧/g, "")
        .trim();
    for (const { id } of modes) role("mode-more", item(id)).click();
    expect(rest()).toBe("");
    choose("c");
    expect(has("mode-confirm")).toBe(true);
    expect(rest()).toBe("");
  });

  it("UI-11: a label or a description of a mode shows its direction characters as marks", () => {
    change(evil);
    expect(role("mode-label").textContent).toBe("a⟨RLO⟩b");
    expect(role("mode-next").textContent).toBe("Now: a⟨RLO⟩b. From the next message: a⟨RLO⟩b.");
    change(ASK);
    role("mode-change").click();
    role("mode-more", item("sandbox")).click();
    expect(role("mode-description", item("sandbox")).textContent).toBe("c⟨RLO⟩d");
    choose("sandbox");
    expect(role("mode-confirm-title").textContent).toBe("Switch to a⟨RLO⟩b?");
    expect(role("mode-confirm-yes").textContent).toBe("Switch to a⟨RLO⟩b");
  });

  it("LANG-2: the name of a mode stays as it is, what it allows is said in Russian", () => {
    again(textsOf("ru"));
    expect(role("mode-label").textContent).toBe("Ask");
    role("mode-change").click();
    expect(role("mode-name", item("sandbox")).textContent).toBe("Sandbox");
    expect(role("mode-brief", item("sandbox")).textContent).toBe("Без вопроса запускает команды.");
  });

  it("LANG-14: a warning is said in Russian", () => {
    again(textsOf("ru"));
    connection.change({ mode: { modes: [ASK, SANDBOX], current: ASK, newChat: ASK } });
    role("mode-change").click();
    root
      .querySelector<HTMLElement>(`[data-mode="${SANDBOX.id}"] [data-role="mode-choice"]`)
      ?.click();
    expect(role("mode-confirm-title").textContent).toBe(`Перейти в режим ${SANDBOX.label}?`);
    expect(role("mode-warnings").textContent).toContain("могут выполняться без вопроса");
  });
});
