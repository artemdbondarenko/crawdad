import { describe, expect, it } from "vitest";
import { ChangesRegistry, ChatRegistry, type Conversation } from "@crawdad/shared";
import { WIDGET_IDS } from "../layout/format";
import { mountPage } from "../layout/mount";
import { WIDGETS } from "./registry";
import type { ChatConnection } from "./widget";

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
  };
  readonly listeners = new Set<(conversation: Conversation) => void>();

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
}

/** Every widget once, in one slot. */
function mountAll(connection: ChatConnection): HTMLElement {
  const root = document.createElement("div");
  document.body.replaceChildren(root);
  mountPage(
    root,
    {
      format: 1,
      variants: [{ root: { region: "app", slots: [{ slot: "all", widgets: [...WIDGET_IDS] }] } }],
    },
    { connection, reload: () => {} },
  );
  return root;
}

describe("widgets", () => {
  it("PAGE-2: the registry has exactly the widgets of the format", () => {
    expect(Object.keys(WIDGETS).sort()).toEqual([...WIDGET_IDS].sort());
  });

  it.each(WIDGET_IDS)(
    "PAGE-2: %s is a custom element cd-<id> in the light DOM with data-widget",
    (id) => {
      const root = mountAll(new FakeConnection());
      const element = root.querySelector<HTMLElement>(`[data-widget="${id}"]`);
      expect(element?.tagName.toLowerCase()).toBe(`cd-${id}`);
      expect(element?.shadowRoot).toBeNull();
      expect(element?.childElementCount).toBeGreaterThan(0);
    },
  );

  it("PAGE-4: a widget moved out and back keeps its content and listens again", () => {
    const connection = new FakeConnection();
    const root = mountAll(connection);
    const composer = root.querySelector<HTMLElement>("cd-composer");
    const field = composer?.querySelector("textarea");
    if (!composer || !field) throw new Error("No composer");
    field.value = "typed";
    const listening = connection.listeners.size;

    composer.remove();
    expect(connection.listeners.size).toBe(listening - 1);
    root.append(composer);
    expect(connection.listeners.size).toBe(listening);
    expect(composer.querySelector("textarea")).toBe(field);
    expect(field.value).toBe("typed");
  });

  it("PAGE-2: a widget connected without the page builds nothing", () => {
    const loose = document.createElement(WIDGETS.status.tag);
    document.body.append(loose);
    expect(loose.childElementCount).toBe(0);
  });
});
