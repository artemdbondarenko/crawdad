import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type RequestItem,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "./layout/builtin";
import { mountPage } from "./layout/mount";
import type { ChatConnection } from "./widgets/widget";

/** Everything by which a script could write a style (`PAGE-5`). */
const STYLE_WRITE =
  /\.style\b|cssText|setProperty|insertRule|CSSStyleSheet|adoptedStyleSheets|setAttribute\(\s*["']style/;

/** The source files of the page: not tests, in the client and in the shared code. */
function sources(): Array<[string, string]> {
  const roots = [import.meta.dirname, join(import.meta.dirname, "../../shared/src")];
  return roots.flatMap((dir) =>
    readdirSync(dir, { recursive: true, encoding: "utf8" })
      .filter((file) => file.endsWith(".ts") && !file.endsWith(".test.ts"))
      .map((file): [string, string] => [file, readFileSync(join(dir, file), "utf8")]),
  );
}

class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: true,
  };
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

  stop(): boolean {
    return true;
  }

  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of [...this.listeners]) listener(this.conversation);
  }
}

describe("scripts write no styles", () => {
  it("PAGE-5: no source of the page writes a style", () => {
    const found = sources().filter(([, text]) => STYLE_WRITE.test(text));
    expect(found.map(([file]) => file)).toEqual([]);
    expect(sources().length).toBeGreaterThan(5);
  });

  it("PAGE-5: the check catches a style written by a script", () => {
    expect(STYLE_WRITE.test('element.style.color = "red";')).toBe(true);
    expect(STYLE_WRITE.test('element.setAttribute("style", "color: red")')).toBe(true);
    expect(STYLE_WRITE.test("sheet.insertRule(rule)")).toBe(true);
  });

  it("PAGE-5: after a message, a request and an answer with highlighted code no element has a style attribute", async () => {
    const root = document.createElement("div");
    document.body.replaceChildren(root);
    const connection = new FakeConnection();
    mountPage(root, BUILTIN_LAYOUT, { connection, buttonPauseMs: 0, reload: () => {} });
    const request: RequestItem = {
      kind: "request",
      requestId: "r1",
      toolKind: "execute",
      title: "Run  ls",
      details: "ls -la\n\n\n‮",
      options: [
        { id: "a", label: "Allow", kind: "allow_once" },
        { id: "r", label: "Decline", kind: "reject_once" },
      ],
      state: "open",
    };
    connection.change({
      markdownVersion: "1.0",
      entries: [
        { kind: "user", text: "list files" },
        {
          kind: "agent",
          id: "a1",
          text: "```java\nclass A {}\n```\n",
          items: [request],
          complete: false,
        },
      ],
    });
    expect(root.querySelector("[data-role=request]")).not.toBeNull();
    await vi.waitFor(() => expect(root.querySelector("[data-token]")).not.toBeNull());
    expect(root.querySelector("[style]")).toBeNull();
  });
});
