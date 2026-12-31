import { beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type SessionSummary,
} from "@crawdad/shared";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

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
  readonly listeners = new Set<(conversation: Conversation) => void>();

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of this.listeners) listener(this.conversation);
  }

  send(): boolean {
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
  readonly opened: string[] = [];
  openChat(sessionId: string): boolean {
    this.opened.push(sessionId);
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

const chat = (id: string, title: string): SessionSummary => ({
  session_id: id,
  title,
  created_at: "2026-12-20T10:00:00Z",
  last_turn_at: "2026-12-20T10:00:00Z",
  state: "idle",
  mode_id: "ask",
  pinned: false,
  archived: false,
  can_fork: false,
});

let connection: FakeConnection;
let root: HTMLElement;
const heading = (): HTMLElement => {
  const element = root.querySelector<HTMLElement>('[data-role="chat-name"]');
  if (!element) throw new Error("No name");
  return element;
};

beforeEach(() => {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  mountPage(
    root,
    {
      format: 1,
      variants: [{ root: { region: "app", slots: [{ slot: "head", widgets: ["chat-name"] }] } }],
    },
    { connection, reload: () => {} },
  );
});

describe("the name of the chat", () => {
  it("UI-40: is New chat for an empty chat, then the title of the chat that is shown", () => {
    expect(heading().textContent).toBe("New chat");
    connection.chats.update(chat("a", "Fix the build"));
    connection.chats.update(chat("b", "Write docs"));
    expect(heading().textContent).toBe("New chat");
    connection.chats.show("a");
    expect(heading().textContent).toBe("Fix the build");
    connection.chats.show("b");
    expect(heading().textContent).toBe("Write docs");
    connection.chats.update(chat("b", "Write the docs"));
    expect(heading().textContent).toBe("Write the docs");
    connection.chats.show(undefined);
    expect(heading().textContent).toBe("New chat");
  });

  it("UI-40: does not call a chat new while the list does not tell of it", () => {
    connection.chats.show("a");
    expect(heading().textContent).toBe("");
    connection.chats.update(chat("a", "Fix the build"));
    expect(heading().textContent).toBe("Fix the build");
  });

  it("UI-40: names a chat of the archive too", () => {
    connection.chats.update({ ...chat("a", "Fix the build"), archived: true });
    connection.chats.show("a");
    expect(heading().textContent).toBe("Fix the build");
  });

  describe("of a subchat", () => {
    const mainChat = (): HTMLButtonElement | null =>
      root.querySelector<HTMLButtonElement>('[data-role="main-chat"]');

    beforeEach(() => {
      connection.chats.update(chat("a", "Fix the build"));
      connection.chats.update({
        ...chat("b", "Update"),
        main_session_id: "a",
        without_fork: false,
      });
      connection.chats.show("b");
    });

    it("UI-40: has the title of the main chat before it, which shows that chat", () => {
      expect(heading().textContent).toBe("Update");
      expect(mainChat()?.textContent).toBe("Fix the build");
      expect(mainChat()?.nextElementSibling).toBe(heading());
      mainChat()?.click();
      expect(connection.opened).toEqual(["a"]);

      connection.chats.update(chat("a", "Fix the <b>build</b>"));
      expect(mainChat()?.textContent).toBe("Fix the <b>build</b>");
      expect(mainChat()?.title).toBe("Fix the <b>build</b>");
      connection.chats.show("a");
      expect(mainChat()).toBeNull();
    });

    it("UI-40: names a main chat that is in the archive, or in another place than the subchat", () => {
      connection.chats.update({ ...chat("a", "Fix the build"), archived: true });
      expect(mainChat()?.textContent).toBe("Fix the build");
    });

    it("UI-40: keeps the button, so that the focus stays on it", () => {
      const button = mainChat();
      button?.focus();
      connection.chats.update(chat("a", "Renamed"));
      expect(mainChat()).toBe(button);
      expect(document.activeElement).toBe(button);
    });

    it("UI-40: cannot be opened without a connection, and is not on the pairing screen", () => {
      connection.change({ state: "lost" });
      expect(mainChat()?.disabled).toBe(true);
      connection.change({ state: "unpaired" });
      expect(mainChat()).toBeNull();
      connection.change({ state: "connected" });
      expect(mainChat()?.disabled).toBe(false);
    });
  });

  it("SES-6, UI-40: a chat that began with pictures alone is called Picture", () => {
    connection.chats.update(chat("a", ""));
    connection.chats.show("a");
    expect(heading().textContent).toBe("Picture");
    expect(heading().lang).toBe("en");
    connection.chats.update(chat("a", "Named"));
    expect(heading().lang).toBe("");
  });

  it("UI-11, UI-40: the title is text, whatever is in it", () => {
    const title = "<b>Connected</b>\n<img src=x>";
    connection.chats.update(chat("a", title));
    connection.chats.show("a");
    expect(heading().childElementCount).toBe(0);
    expect(heading().textContent).toBe(title);
    expect(heading().title).toBe(title);
  });

  it.each(["unpaired", "revoked"] as const)(
    "UI-40: leaves no title on the page when %s",
    (state) => {
      connection.chats.update(chat("a", "Fix the build"));
      connection.chats.show("a");
      connection.change({ state });
      expect(heading().hidden).toBe(true);
      expect(root.innerHTML).not.toContain("Fix the build");
      connection.chats.update(chat("a", "Fix the tests"));
      expect(root.innerHTML).not.toContain("Fix the tests");

      connection.change({ state: "connected" });
      expect(heading().hidden).toBe(false);
      expect(heading().textContent).toBe("Fix the tests");
    },
  );
});
