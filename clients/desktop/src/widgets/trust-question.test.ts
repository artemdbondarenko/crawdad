import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  textsOf,
  type Conversation,
  type TrustItem,
  type TrustQuestion,
} from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const HOOK: TrustItem = {
  path: "fake-hooks.txt",
  kind: "hook",
  name: "lint",
  change: "new",
  checked: true,
};
const TEXT: TrustItem = {
  path: "FAKE.md",
  kind: "instructions",
  change: "changed",
  checked: true,
  diff: "-Be long.\n+Be brief.",
};
const QUESTION: TrustQuestion = {
  adapter: "fake",
  folder: "/src/project",
  items: [HOOK, TEXT],
  unchanged: 0,
  canTrust: true,
};

class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: false,
    canStop: false,
    trust: QUESTION,
  };
  given = 0;
  asked = 0;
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
    this.given++;
    return true;
  }
  askAgain(): boolean {
    this.asked++;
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
  ask(question: Partial<TrustQuestion>): void {
    this.change({ canSend: false, trust: { ...QUESTION, ...question } });
  }
  trusted(): void {
    const { visit, state, entries, canStop } = this.conversation;
    this.conversation = { visit, state, entries, canStop, canSend: true };
    this.change({});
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

function role<T extends HTMLElement = HTMLElement>(name: string): T {
  const element = root.querySelector<T>(`[data-role="${name}"]`);
  if (!element) throw new Error(`No ${name}`);
  return element;
}
const has = (name: string): boolean => root.querySelector(`[data-role="${name}"]`) !== null;
const field = (): HTMLTextAreaElement => {
  const element = root.querySelector("textarea");
  if (!element) throw new Error("No field");
  return element;
};
const NOT_CHECKED =
  "Not checked: scripts, imports and files that these refer to, instructions in subfolders, Git hooks " +
  "and build scripts. The agent may run them.";

describe("the question about trust in the folder", () => {
  it("UI-34, UI-42: stands above the field, which is disabled, says why and keeps its text", () => {
    connection.trusted();
    expect(role("trust").hidden).toBe(true);
    expect(field().hidden).toBe(false);
    field().value = "half a thought";

    connection.ask({});
    expect(role("trust").hidden).toBe(false);
    expect(field().hidden).toBe(false);
    expect(field().disabled).toBe(true);
    expect(field().value).toBe("half a thought");
    expect(field().placeholder).toBe("Answer the question above first");
    // Between them is only the line about a dictation, which has nothing to say.
    expect(role("trust").nextElementSibling).toBe(role("voice-status"));
    expect(role("voice-status").hidden).toBe(true);
    expect(role("voice-status").nextElementSibling).toBe(role("chat"));

    connection.trusted();
    expect(field().disabled).toBe(false);
    expect(field().placeholder).toBe("");
    expect(field().value).toBe("half a thought");
  });

  it("UI-34: puts a text that came back into the field, once", () => {
    connection.change({ returned: { id: 1, text: "sent" } });
    expect(field().value).toBe("sent");
    field().value = "edited";
    connection.change({});
    expect(field().value).toBe("edited");
    connection.change({ returned: { id: 2, text: "sent" } });
    expect(field().value).toBe("sent\nedited");
  });

  it("UI-15: Stop stays while an answer goes on without the trust", () => {
    connection.change({ canStop: true });
    expect(role("stop").hidden).toBe(false);
    expect(role("chat").hidden).toBe(false);
  });

  it("UI-35: shows what can run first, then instructions with their changes, then what is not checked", () => {
    expect([...role("trust").children].map((child) => child.textContent)).toEqual([
      "Do you trust this folder?",
      "Agent: fake. Folder:",
      "/src/project",
      "Can run or allow commands",
      "new Hook lint in fake-hooks.txt",
      "Instructions and skills",
      "changed Instructions FAKE.md-Be long.\n+Be brief.",
      NOT_CHECKED,
      "TrustDon't trust",
      // The end and the sign of STYLE-7.
      "",
      "More below ↓",
    ]);
  });

  it("UI-35: names every kind, a link that leads outside and what is not checked", () => {
    const kinds = ["mcp_server", "rule", "environment", "settings", "skill"] as const;
    connection.ask({
      items: [
        ...kinds.map((kind): TrustItem => ({ path: "p", kind, change: "removed", checked: true })),
        { path: "q", kind: "settings", change: "new", checked: false, link: "outside" },
        { path: "r", kind: "settings", change: "new", checked: true, link: "inside" },
      ],
    });
    expect([...root.querySelectorAll("[data-trust-kind]")].map((item) => item.textContent)).toEqual(
      [
        "removed MCP server p",
        "removed Rule p",
        "removed Environment variable p",
        "removed Settings p",
        "new Settings q → outside the repository Not checked",
        "new Settings r",
        "removed Skill p",
      ],
    );
  });

  it("UI-35: tells how much is as before, or that there is nothing at all", () => {
    connection.ask({ items: [HOOK], unchanged: 1 });
    expect(role("trust-unchanged").textContent).toBe("1 item is as you trusted before.");
    connection.ask({ items: [], unchanged: 3 });
    expect(role("trust-unchanged").textContent).toBe("3 items are as you trusted before.");
    expect(has("trust-empty")).toBe(false);
    connection.ask({ items: [] });
    expect(role("trust-empty").textContent).toBe("The agent found no configuration here.");
    expect(role("trust-unchecked").textContent).toBe(NOT_CHECKED);
  });

  it("UI-35: the line of the service about cut changes is a mark, the same words of a file are not", () => {
    const line = "[The rest of the changes was cut.]";
    connection.ask({ items: [{ ...TEXT, diff: `+a\n${line}\n+b\n${line}` }] });
    const diff = role("trust-diff");
    expect(diff.textContent).toBe(`+a\n${line}\n+b${line}`);
    expect(diff.querySelectorAll('[data-role="cut"]')).toHaveLength(1);
    expect(diff.lastElementChild?.textContent).toBe(line);
    connection.ask({ items: [{ ...TEXT, diff: `${line}\n+b` }] });
    expect(role("trust-diff").querySelector('[data-role="cut"]')).toBeNull();
  });

  it("UI-11: the name of the adapter shows its direction characters as marks", () => {
    connection.ask({ adapter: "a\u202eb" });
    expect(role("trust-adapter").textContent).toBe("Agent: a⟨RLO⟩b. Folder:");
  });

  it("LANG-1, LANG-14: every word of the question is from the table", () => {
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, texts: bracketedTexts(), reload: () => {} });
    const outside = (): string | undefined => {
      const box = role("trust").cloneNode(true) as HTMLElement;
      // Names, paths and lines are of the repository, and may stand inside a phrase.
      for (const own of box.querySelectorAll("strong, code, pre, [data-role=trust-folder]")) {
        own.remove();
      }
      return box.textContent?.replace(/⟦[^⟦⟧]*⟧/g, "").trim();
    };
    const kinds = [
      "hook",
      "mcp_server",
      "rule",
      "environment",
      "settings",
      "skill",
      "instructions",
    ] as const;
    connection.ask({
      items: kinds.flatMap((kind): TrustItem[] => [
        { path: "p", kind, change: "removed", checked: true },
        { path: "p", name: "n", kind, change: "new", checked: false, link: "outside" },
      ]),
      unchanged: 2,
    });
    expect(outside()).toBe("");
    connection.ask({ items: [] });
    expect(outside()).toBe("");
    role("trust-decline").click();
    expect(outside()).toBe("");
  });

  it("LANG-14: says in Russian how much is as before", () => {
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, texts: textsOf("ru"), reload: () => {} });
    for (const [unchanged, words] of [
      [1, "1 элемент такой же, каким вы ему доверяли раньше."],
      [3, "3 элемента такие же, какими вы им доверяли раньше."],
      [5, "5 элементов такие же, какими вы им доверяли раньше."],
    ] as const) {
      connection.ask({ unchanged });
      expect(role("trust-unchanged").textContent).toBe(words);
    }
  });

  it("UI-11, UI-12: text of the repository is never markup and cannot hide its direction", () => {
    const evil = "<b>x</b>\u202egpj";
    connection.ask({
      folder: evil,
      items: [
        { ...HOOK, path: evil, name: evil },
        { ...TEXT, diff: `+${evil}` },
      ],
    });
    expect(role("trust").querySelector("b")).toBeNull();
    for (const name of ["trust-folder", "trust-path", "trust-name"]) {
      expect(role(name).textContent).toBe("<b>x</b>⟨RLO⟩gpj");
    }
    expect(role("trust-diff").textContent).toBe("+<b>x</b>⟨RLO⟩gpj");
  });

  it("UI-36: Trust waits until everything is shown, and answers", () => {
    connection.ask({ canTrust: false });
    expect(role<HTMLButtonElement>("trust-give").disabled).toBe(true);
    connection.ask({});
    role("trust-give").click();
    expect(connection.given).toBe(1);
  });

  it("UI-39: Trust does nothing right after it has appeared, with the pause of the page", () => {
    root.replaceChildren();
    mountPage(root, BUILTIN_LAYOUT, { connection, reload: () => {} });
    role("trust-give").click();
    expect(connection.given).toBe(0);
  });

  it("UI-36: Don't trust sends nothing and leaves a way back to the question", () => {
    role("trust-decline").click();
    expect(connection.given).toBe(0);
    expect(role("trust-declined").textContent).toBe(
      "The agent does not run in a folder you do not trust.",
    );
    expect(has("trust-give")).toBe(false);

    role("trust-show").click();
    expect(has("trust-give")).toBe(true);

    // Once the folder is trusted, the next question is shown whole again.
    role("trust-decline").click();
    connection.trusted();
    connection.ask({});
    expect(has("trust-give")).toBe(true);
  });

  it("UI-37: shows why the question cannot be read, with a button to try again", () => {
    connection.change({
      trust: {
        items: [],
        unchanged: 0,
        canTrust: false,
        problem: { message: "FAKE.md cannot be read" },
      },
    });
    expect(role("trust-problem").textContent).toBe("FAKE.md cannot be read");
    expect(has("trust-give")).toBe(false);
    role("trust-again").click();
    expect(connection.asked).toBe(1);

    connection.change({ trust: { items: [], unchanged: 0, canTrust: false } });
    expect(has("trust-problem")).toBe(false);
    expect(role("trust-reading").textContent).toContain("Reading");
  });

  it("is drawn again only when it has changed, so a button keeps the focus", () => {
    const trust = role("trust-give");
    connection.change({ entries: [{ kind: "notice", notice: "no_client" }] });
    expect(role("trust-give")).toBe(trust);
  });
});
