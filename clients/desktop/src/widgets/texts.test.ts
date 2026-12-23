import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { ChatRegistry, textsOf, type Conversation, type Texts } from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const yes = (): boolean => true;
const AT = "2026-12-22T21:05:07Z";

/** The page in the words of `texts`, connected, with one chat in the list. */
function page(texts: Texts, state: Conversation["state"] = "connected"): HTMLElement {
  const chats = new ChatRegistry();
  const connection: ChatConnection = {
    chats,
    conversation: {
      visit: 0,
      state,
      entries: [],
      canSend: true,
      canStop: false,
      markdownVersion: "1.0",
    },
    subscribe: () => () => {},
    start: () => {},
    send: yes,
    stop: yes,
    setMode: yes,
    setNewChatMode: yes,
    giveTrust: yes,
    askAgain: yes,
    newChat: yes,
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
    const buttons = [...root.querySelectorAll('[data-role="chat"] button')];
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

  it("LANG-6: the date of a chat is written as in the locale of the page", () => {
    const texts = textsOf("ru", "ru-RU");
    expect(said(page(texts), "chat-time")).toBe(texts.dateTime(new Date(AT)));
    expect(said(page(texts), "chat-time")).toMatch(/^2[23]\.12\.2026, /);
  });
});
