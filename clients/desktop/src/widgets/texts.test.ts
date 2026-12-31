import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  textsOf,
  type Conversation,
  type Texts,
} from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const yes = (): boolean => true;
const AT = "2026-12-22T21:05:07Z";

/** The page in the words of `texts`, connected, with one chat in the list. */
function page(
  texts: Texts,
  state: Conversation["state"] = "connected",
  entries: Conversation["entries"] = [],
): HTMLElement {
  const chats = new ChatRegistry();
  const connection: ChatConnection = {
    chats,
    changes: new ChangesRegistry(),
    conversation: {
      visit: 0,
      state,
      entries,
      canSend: true,
      canStop: false,
      markdownVersion: "1.0",
    },
    subscribe: () => () => {},
    start: () => {},
    sendWithPictures: () => Promise.resolve(true),
    send: yes,
    stop: yes,
    setMode: yes,
    setNewChatMode: yes,
    giveTrust: yes,
    askAgain: yes,
    newChat: yes,
    renameChat: yes,
    pinChat: yes,
    archiveChat: yes,
    deleteChat: yes,
    openChat: yes,
    loadOlder: yes,
    answer: yes,
    answerPairing: yes,
  };
  const root = document.createElement("div");
  document.body.replaceChildren(root);
  mountPage(root, BUILTIN_LAYOUT, { connection, texts, reload: () => {} });
  chats.update({
    session_id: "a",
    title: "Chat a",
    created_at: AT,
    last_turn_at: AT,
    state: "idle",
    mode_id: "ask",
  } as Parameters<typeof chats.update>[0]);
  return root;
}
const said = (root: HTMLElement, role: string): string | null | undefined =>
  root.querySelector(`[data-role="${role}"]`)?.textContent;

beforeEach(() => document.body.replaceChildren());
afterEach(() => document.body.replaceChildren());

describe("the language of the page", () => {
  it("LANG-1: the widgets take their texts from the table", () => {
    const root = page(bracketedTexts());
    expect(said(root, "status")).toBe("⟦Connected⟧");
    expect(said(root, "new-chat")).toBe("⟦New chat⟧");
    expect(said(root, "chat-name")).toBe("⟦New chat⟧");
    expect(root.querySelector("textarea")?.getAttribute("aria-label")).toBe("⟦Message⟧");
    const buttons = [...root.querySelectorAll('[data-role="chat"] > button')];
    expect(buttons.map((button) => button.getAttribute("aria-label"))).toEqual([
      "⟦Dictate⟧",
      "⟦Send⟧",
      "⟦Stop⟧",
    ]);
  });

  it("LANG-1: every state of the connection is said in Russian", () => {
    const states = [
      ["connecting", "Подключение…"],
      ["lost", "Связь потеряна"],
      ["revoked", "Сопряжение этого устройства отменено"],
    ] as const;
    for (const [state, text] of states) {
      expect(said(page(textsOf("ru"), state), "status")).toBe(text);
    }
  });

  it("LANG-1, LANG-14: every word of the client in the conversation is from the table", () => {
    const answer = { kind: "agent", text: "", items: [], complete: false } as const;
    const root = page(bracketedTexts(), "connected", [
      { kind: "user", text: "" },
      { ...answer, id: "m1", stopped: true, items: [] },
      { ...answer, id: "m2", interrupted: true, items: [] },
      { ...answer, id: "m3", beginningMissing: true, items: [] },
      {
        ...answer,
        id: "m4",
        items: [{ kind: "tool", toolId: "t", toolKind: "read", title: "", status: "failed" }],
      },
      { kind: "error", problem: "first_text_lost" },
      { kind: "notice", notice: "context_lost" },
      { kind: "notice", notice: "mode_owner", mode: "", device: "" },
    ]);
    const list = root.querySelector('[data-role="messages"]');
    expect(list?.children).toHaveLength(8);
    // What is left without the phrases of the table is the dash between a title and a status.
    expect(list?.textContent?.replace(/⟦[^⟦⟧]*⟧/g, "").trim()).toBe("—");
    expect(root.querySelector('[data-role="older"]')?.textContent).toBe("⟦Earlier messages⟧");
  });

  it("LANG-1, LANG-14: every word of the client around the chats and in a block of code is from the table", () => {
    const text = "```\n" + "a\n".repeat(40) + "\u200b\u0001\n```";
    const root = page(bracketedTexts(), "connected", [
      { kind: "agent", id: "m1", text, items: [], complete: true },
    ]);
    const sort = root.querySelector('[data-role="chat-sort"]');
    expect([...(sort?.querySelectorAll("option") ?? [])].map((one) => one.textContent)).toEqual([
      "⟦Last message⟧",
      "⟦Newest⟧",
      "⟦Title⟧",
    ]);
    expect(sort?.parentElement?.textContent).toMatch(/^⟦Sort by /);
    // The sign of the warning is not a word.
    expect(said(root, "code-copy")).toBe("⟦Copy 41 lines⟧!");
    expect(said(root, "code-more")).toBe("⟦Show all 41 lines⟧");
    expect(said(root, "code-warning-text")).toMatch(/^⟦This code has 2 invisible .*⟧$/);
    expect(root.querySelector('[data-role="code-language"] option')?.textContent).toBe(
      "⟦Plain text⟧",
    );
  });

  it("LANG-1, LANG-14: every word of the pairing screen is from the table", () => {
    const form = page(bracketedTexts(), "unpaired").querySelector('[data-role="pairing"]');
    expect(form?.textContent?.replace(/⟦[^⟦⟧]*⟧/g, "")).toBe("");
    const code = form?.querySelector("input");
    expect(code?.placeholder).toBe("⟦6-digit code⟧");
    expect(code?.getAttribute("aria-label")).toBe("⟦Pairing code⟧");
    form?.dispatchEvent(new Event("submit", { cancelable: true }));
    expect(form?.querySelector('[data-role="pairing-error"]')?.textContent).toBe(
      "⟦Enter the 6-digit code⟧",
    );
  });

  it("LANG-5: the page names its language, and the texts of others are in an unknown one", () => {
    const root = page(textsOf("ru"), "connected", [
      { kind: "user", text: "hi" },
      {
        kind: "agent",
        id: "m1",
        text: "```\na\n```",
        stopped: true,
        items: [{ kind: "tool", toolId: "t", toolKind: "read", title: "x", status: "failed" }],
        complete: true,
      },
    ]);
    expect(document.documentElement.lang).toBe("ru");
    /** The language a screen reader takes for the element. */
    const language = (role: string): string | null | undefined =>
      root.querySelector(`[data-role="${role}"]`)?.closest("[lang]")?.getAttribute("lang");
    for (const own of ["stopped", "tool-status", "code-copy", "status"]) {
      expect(language(own), own).toBe("ru");
    }
    for (const other of ["tool", "chat-title"]) expect(language(other), other).toBe("");
    for (const text of root.querySelectorAll('[data-role="messages"] > li, pre')) {
      expect(text.getAttribute("lang")).toBe("");
    }
  });

  it("LANG-6: the date of a chat is written as in the locale of the page", () => {
    const texts = textsOf("ru", "ru-RU");
    expect(said(page(texts), "chat-time")).toBe(texts.dateTime(new Date(AT)));
    expect(said(page(texts), "chat-time")).toMatch(/^2[23]\.12\.2026, /);
  });
});
