import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type ChangedFileEntry,
  type ChangesStatus,
  type Conversation,
  type SessionSummary,
} from "@crawdad/shared";
import { Dictation } from "../voice/dictation";
import type { ChatConnection } from "../widgets/widget";
import { BUILTIN_LAYOUT } from "./builtin";
import type { Layout } from "./format";
import { mountPage } from "./mount";

/** A connection whose conversation the test sets. */
class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
  readonly asked: { type: string }[] = [];
  readonly changes = new ChangesRegistry((message) => this.asked.push(message));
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

  get subscribers(): number {
    return this.listeners.size;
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

/** Plays `matchMedia`: the test says which queries match and when that changes. */
class FakeMedia {
  private readonly lists = new Map<string, EventTarget & { matches: boolean }>();

  readonly matchMedia = (query: string): MediaQueryList => {
    let list = this.lists.get(query);
    if (!list) {
      list = Object.assign(new EventTarget(), { matches: false });
      this.lists.set(query, list);
    }
    return list as unknown as MediaQueryList;
  };

  set(query: string, matches: boolean): void {
    const list = this.lists.get(query);
    if (!list) throw new Error(`Nobody asked for ${query}`);
    list.matches = matches;
    list.dispatchEvent(new Event("change"));
  }
}

const WIDE = "(min-width: 48rem)";

const chatOf = (id: string, state: SessionSummary["state"]): SessionSummary => ({
  session_id: id,
  title: `Chat ${id}`,
  created_at: "2026-12-01T10:00:00Z",
  last_turn_at: "2026-12-01T10:00:00Z",
  state,
  mode_id: "ask",
  pinned: false,
  can_fork: false,
  archived: false,
});

/** The example of the spec: the header only on a wide screen, the status inside the chat otherwise. */
const TWO_VARIANTS: Layout = {
  format: 1,
  variants: [
    {
      media: WIDE,
      root: {
        region: "app",
        slots: [
          { slot: "head", widgets: ["title", "status", "new-chat"] },
          {
            slot: "main",
            screens: { pairing: ["pairing"], chat: ["conversation", "composer"] },
          },
        ],
      },
    },
    {
      root: {
        region: "app",
        slots: [
          {
            slot: "main",
            screens: { pairing: ["pairing"], chat: ["status", "conversation", "composer"] },
          },
        ],
      },
    },
  ],
};

let root: HTMLElement;
let connection: FakeConnection;
let media: FakeMedia;

function mount(layout: Layout): void {
  mountPage(root, layout, { connection, matchMedia: media.matchMedia, reload: () => {} });
}

const one = (selector: string): HTMLElement => {
  const found = root.querySelectorAll<HTMLElement>(selector);
  expect(found).toHaveLength(1);
  return found[0] as HTMLElement;
};

beforeEach(() => {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  media = new FakeMedia();
});

describe("mountPage", () => {
  it("LAYOUT-1: puts slots inside regions and widgets inside slots", () => {
    mount({
      format: 1,
      variants: [
        {
          root: {
            region: "app",
            slots: [
              {
                slot: "side",
                regions: [{ region: "bar", slots: [{ slot: "top", widgets: ["status"] }] }],
              },
              { slot: "main", widgets: ["title"] },
            ],
          },
        },
      ],
    });
    expect(root.children).toHaveLength(1);
    expect(
      one("[data-region=app] > [data-slot=side] > [data-region=bar] > [data-slot=top] > cd-status"),
    ).toBeTruthy();
    expect(one("[data-region=app] > [data-slot=main] > cd-title")).toBeTruthy();
  });

  it("PAGE-3, S-UIPKG-5: creates only the widgets the layout places and adds no conversation", () => {
    mount({
      format: 1,
      variants: [
        { root: { region: "app", slots: [{ slot: "head", widgets: ["title", "status"] }] } },
      ],
    });
    expect([...root.querySelectorAll("[data-widget]")].map((element) => element.tagName)).toEqual([
      "CD-TITLE",
      "CD-STATUS",
    ]);
    connection.change({
      entries: [{ kind: "agent", id: "a1", text: "hi", items: [], complete: true }],
    });
    expect(root.querySelector("cd-conversation, cd-composer, [data-role=messages]")).toBeNull();
  });

  it("PAGE-4, LAYOUT-4: uses the first matching variant and moves the same widgets when the match changes", () => {
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    mount(TWO_VARIANTS);
    expect(one("[data-slot=head] > cd-status")).toBeTruthy();
    const composer = one("cd-composer");
    const field = one("textarea");
    (field as HTMLTextAreaElement).value = "half typed";

    media.set(WIDE, false);
    expect(root.querySelector("[data-slot=head]")).toBeNull();
    expect(one("[data-screen=chat] > cd-status")).toBeTruthy();
    expect(one("cd-composer")).toBe(composer);
    expect((one("textarea") as HTMLTextAreaElement).value).toBe("half typed");
    expect(root.querySelector("cd-title")).toBeNull();

    media.set(WIDE, true);
    expect(one("cd-composer")).toBe(composer);
    expect(one("cd-title")).toBeTruthy();
  });

  it("PAGE-4: a widget moved to another variant follows the conversation, one that left it does not", () => {
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    mount(TWO_VARIANTS);
    const subscribed = connection.subscribers;
    media.set(WIDE, false);
    // title and new-chat left the page; they no longer listen.
    expect(connection.subscribers).toBe(subscribed - 2);
    connection.change({ state: "lost" });
    expect(one("[data-role=status]").dataset["state"]).toBe("lost");
  });

  it("LAYOUT-4: uses the last variant when the browser cannot evaluate media", () => {
    mountPage(root, TWO_VARIANTS, { connection, reload: () => {} });
    expect(root.querySelector("[data-slot=head]")).toBeNull();
    expect(one("[data-screen=chat] > cd-status")).toBeTruthy();
  });

  it("LAYOUT-5: shows the pairing sub-screen while unpaired and the chat one after pairing", () => {
    connection.conversation = { ...connection.conversation, state: "unpaired" };
    mount(BUILTIN_LAYOUT);
    const pairing = one("[data-slot=main] > [data-screen=pairing]");
    const chat = one("[data-slot=main] > [data-screen=chat]");
    expect([pairing.hidden, chat.hidden]).toEqual([false, true]);

    connection.change({ state: "connected" });
    expect([pairing.hidden, chat.hidden]).toEqual([true, false]);

    connection.change({ state: "revoked" });
    expect([pairing.hidden, chat.hidden]).toEqual([false, true]);
  });

  it("LAYOUT-5, PAGE-4: a widget on both sub-screens is one element in the sub-screen shown", () => {
    connection.conversation = { ...connection.conversation, state: "unpaired" };
    mount({
      format: 1,
      variants: [
        {
          root: {
            region: "app",
            slots: [
              {
                slot: "main",
                screens: { pairing: ["title", "pairing"], chat: ["title", "composer"] },
              },
            ],
          },
        },
      ],
    });
    const title = one("cd-title");
    expect(title.parentElement?.dataset["screen"]).toBe("pairing");
    connection.change({ state: "connected" });
    expect(one("cd-title")).toBe(title);
    expect(title.parentElement?.dataset["screen"]).toBe("chat");
  });

  it("LAYOUT-6: names of the layout reach the page only as values of three attributes", () => {
    mount({
      format: 1,
      variants: [
        {
          root: {
            region: "zz-region",
            slots: [
              { slot: "zz-slot", widgets: ["status"] },
              { slot: "zz-screens", screens: { pairing: [], chat: [] } },
            ],
          },
        },
      ],
    });
    const html = root.outerHTML;
    const uses = [...html.matchAll(/zz-[a-z]+/g)].length;
    const allowed = [...html.matchAll(/data-(?:region|slot|widget)="zz-[a-z]+"/g)].length;
    expect(uses).toBe(3);
    expect(allowed).toBe(3);
    for (const element of root.querySelectorAll("*")) {
      expect(element.id).toBe("");
      expect(element.className).toBe("");
    }
  });

  /** Chats beside the chat; in a window that is not wide one of them at a time. */
  const COLUMNS: Layout = (() => {
    const chats = { slot: "side", column: "chats", widgets: ["new-chat", "chat-list"] } as const;
    const chat = {
      slot: "talk",
      column: "chat",
      screens: { pairing: ["pairing"], chat: ["conversation", "composer"] },
    } as const;
    return {
      format: 1,
      variants: [
        { media: WIDE, root: { region: "app", slots: [chats, chat] } },
        { one_of: ["chats", "chat"], root: { region: "app", slots: [chats, chat] } },
      ],
    };
  })();
  const click = (column: string, role: string): void =>
    one(`[data-column=${column}] [data-role=${role}]`).click();

  it("LAYOUT-7, LAYOUT-9, PAGE-4: a folded column hides its widgets and keeps them, in the next variant too", () => {
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    mount(COLUMNS);
    const field = one("textarea") as HTMLTextAreaElement;
    field.value = "half typed";
    click("chat", "column-fold");
    expect(field.closest("[hidden]")).not.toBeNull();
    expect(one("cd-chat-list").closest("[hidden]")).toBeNull();

    media.set(WIDE, false);
    expect(one("[data-column=chat]").hasAttribute("data-folded")).toBe(true);
    click("chat", "column-strip");
    expect(one("textarea")).toBe(field);
    expect(field.value).toBe("half typed");
    expect(field.closest("[hidden]")).toBeNull();
    expect(one("[data-column=chats]").hasAttribute("data-folded")).toBe(true);
  });

  it("LAYOUT-9: the pairing screen has no strips and no buttons that fold", () => {
    mount(COLUMNS);
    click("chat", "column-strip");
    click("chats", "column-strip");
    connection.change({ state: "revoked" });
    expect(one("cd-pairing").closest("[hidden]")).toBeNull();
    for (const part of root.querySelectorAll<HTMLElement>(
      "[data-role=column-head], [data-role=column-strip]",
    )) {
      expect(part.hidden).toBe(true);
    }
    connection.change({ state: "connected" });
    expect(one("[data-column=chat]").hasAttribute("data-folded")).toBe(true);
  });

  it("LAYOUT-10, VOICE-9: folding the chat drops the recording, folding the chats does not", () => {
    const dictation = new Dictation(connection);
    const drop = vi.spyOn(dictation, "drop");
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    mountPage(root, COLUMNS, { connection, dictation, matchMedia: media.matchMedia });
    click("chats", "column-fold");
    expect(drop).not.toHaveBeenCalled();
    click("chats", "column-strip");
    click("chat", "column-fold");
    expect(drop).toHaveBeenCalledOnce();
  });

  it("UIPKG-9, LAYOUT-7: default has four columns in a wide window, one of three beside the chat in a medium one, and none in a narrow one", () => {
    const columns = (): (string | undefined)[] =>
      [...root.querySelectorAll<HTMLElement>("[data-column]")].map(
        (slot) => slot.dataset["column"],
      );
    mount(BUILTIN_LAYOUT);
    expect(root.querySelector("[data-column], [data-role^=column]")).toBeNull();

    media.set(WIDE, true);
    const folded = (): (string | undefined)[] =>
      [...root.querySelectorAll<HTMLElement>("[data-folded]")].map((one) => one.dataset["column"]);
    expect(columns()).toEqual(["chats", "chat", "changes", "file"]);
    expect(folded()).toEqual(["chats", "file"]);
    media.set("(min-width: 70rem)", true);
    expect(columns()).toEqual(["chats", "chat", "changes", "file"]);
    expect(folded()).toEqual(["file"]);
    const inside = (column: string): (string | undefined)[] =>
      [...root.querySelectorAll<HTMLElement>(`[data-column=${column}] [data-widget]`)]
        .filter((widget) => !widget.closest("[hidden]"))
        .map((widget) => widget.dataset["widget"]);
    expect(inside("chats")).toEqual(["new-chat", "chat-list"]);
    expect(inside("chat")).toEqual([
      "chat-name",
      "status",
      "pairing-request",
      "conversation",
      "composer",
      "mode",
    ]);
    expect(inside("changes")).toEqual(["changes"]);
    click("chats", "column-fold");
    media.set("(min-width: 70rem)", false);
    media.set(WIDE, false);
    expect(columns()).toEqual([]);
    expect(one("cd-chat-list").closest("[hidden]")).toBeNull();
  });

  it("LAYOUT-7, UI-38: the strips are hidden before a widget is in the page and looks for its place", () => {
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    const replace = root.replaceChildren.bind(root);
    const strips: boolean[] = [];
    root.replaceChildren = (...nodes) => {
      for (const node of nodes) {
        if (!(node instanceof HTMLElement)) continue;
        const found = node.querySelectorAll<HTMLElement>("[data-role=column-strip]");
        strips.push(...[...found].map((strip) => strip.hasAttribute("hidden")));
      }
      replace(...nodes);
    };
    mount(BUILTIN_LAYOUT);
    expect(strips).toEqual([false, true, true, false]);
  });

  it("LAYOUT-9, UI-62: the archive stays unfolded in the list while the chats are folded", () => {
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    connection.chats.update({ ...chatOf("1", "idle"), archived: true });
    mount(BUILTIN_LAYOUT);
    // jsdom does not scroll.
    one("[data-role=archive-list]").scrollIntoView = () => {};
    one("[data-role=archive-toggle]").click();
    expect(one("[data-role=archive-list]").hidden).toBe(false);
    click("chats", "column-fold");
    expect(one("[data-role=archive-list]").closest("[hidden]")).not.toBeNull();
    click("chats", "column-strip");
    expect(one("[data-role=archive-list]").closest("[hidden]")).toBeNull();
    expect(one("[data-role=archive-toggle]").getAttribute("aria-expanded")).toBe("true");
  });

  it("LAYOUT-10: a strip says that the chat or another one waits for the owner, until the answer", () => {
    media.matchMedia(WIDE);
    media.set(WIDE, true);
    connection.chats.show("1");
    connection.chats.update(chatOf("1", "waiting"));
    mount(COLUMNS);
    const waiting = (): string[] =>
      [...root.querySelectorAll<HTMLElement>("[data-role=column-sign]")]
        .filter((sign) => !sign.hidden)
        .map((sign) => sign.closest<HTMLElement>("[data-column]")?.dataset["column"] ?? "");
    expect(waiting()).toEqual(["chat"]);
    connection.chats.update({ ...chatOf("2", "waiting"), archived: true });
    expect(waiting()).toEqual(["chats", "chat"]);
    connection.chats.update(chatOf("1", "answering"));
    expect(waiting()).toEqual(["chats"]);
    connection.chats.show("2");
    expect(waiting()).toEqual(["chat"]);
    connection.chats.update(chatOf("2", "idle"));
    expect(waiting()).toEqual([]);

    // What else asks the owner in the chat.
    const asked = connection.conversation;
    connection.change({ trust: { items: [], unchanged: 0, canTrust: true } });
    expect(waiting()).toEqual(["chat"]);
    connection.conversation = asked;
    const request = {
      ...{ requestId: "r", name: "Phone", check: "1", address: "192.0.2.1" },
      ...{ userAgent: null, endsAt: 0 },
    };
    connection.change({ pairingRequest: { ...request, state: "open" } });
    expect(waiting()).toEqual(["chat"]);
    connection.change({ pairingRequest: { ...request, state: "closed" } });
    expect(waiting()).toEqual([]);
  });

  it("PAGE-2: sets the window title even without the title widget", () => {
    document.title = "";
    mount({ format: 1, variants: [{ root: { region: "app", slots: [] } }] });
    expect(document.title).toBe("Crawdad (desktop)");
  });
});

describe("the changes in the page of default", () => {
  const WIDEST = "(min-width: 70rem)";
  const file = (path: string, more: Partial<ChangedFileEntry> = {}): ChangedFileEntry => ({
    ...{ kind: "file", path, file_id: path, change: "changed", content: "text", ...more },
  });
  const FILES = [file("src/app.ts"), file("notes.txt", { change: "new", untracked: true })];
  let revision = 0;

  /** The service has counted, and answers when it is asked for the list. */
  const count = (entries: ChangedFileEntry[], more: Partial<ChangesStatus> = {}): void => {
    const name = `r${++revision}`;
    const status = {
      ...{ revision: name, state: "ready" as const, files: entries.length },
      untracked: entries.filter(({ untracked }) => untracked).length,
      ...{ hidden_files: 0, hidden_folders: 0, closed_folders: 0, nested: 0, recent: 0 },
      ...more,
    };
    connection.changes.told({ type: "changes.changed", ...status });
    list(entries);
  };
  const list = (entries: ChangedFileEntry[]): void =>
    connection.changes.page({
      ...{ type: "changes.page", revision: `r${revision}`, entries, next_cursor: null },
    });
  const answer = (path: string, ...added: string[]): void =>
    connection.changes.filePage({
      ...{ type: "changes.file.page", revision: `r${revision}`, file_id: path, next_cursor: null },
      lines: added.map((text) => ({ change: "added", text })),
    });
  const open = (width: "wide" | "medium" | "narrow"): void => {
    media.matchMedia(WIDE);
    media.set(WIDE, width !== "narrow");
    media.matchMedia(WIDEST);
    media.set(WIDEST, width === "wide");
    connection.changes.connected();
    mount(BUILTIN_LAYOUT);
  };
  const part = (column: string, role: string): HTMLElement =>
    one(`[data-column=${column}] > [data-role=${role}]`);
  const unfolded = (): (string | undefined)[] =>
    [...root.querySelectorAll<HTMLElement>("[data-column]:not([data-folded])")].map(
      (slot) => slot.dataset["column"],
    );
  const press = (path: string): void => {
    const names = [
      ...root.querySelectorAll<HTMLElement>("[data-role=changes-file] [data-role=file-name]"),
    ];
    names.find((name) => path.endsWith(name.textContent))?.click();
  };
  const watched = (): unknown[] =>
    connection.asked
      .filter(({ type }) => type === "changes.watch")
      .map((ask) => "open" in ask && ask.open);

  it("S-CHG-1, VIEW-1, VIEW-2: the owner chooses a file while a message is half typed", () => {
    open("wide");
    const field = one("textarea") as HTMLTextAreaElement;
    field.value = "half typed";
    field.focus();
    count([]);
    expect(one("cd-changes [data-role=changes-message]").textContent).toBe(
      "No changes since the last commit",
    );
    part("file", "column-strip").click();
    expect(unfolded()).toEqual(["chats", "chat", "changes"]);

    count(FILES);
    expect(part("changes", "column-head").textContent).toContain("2");
    press("src/app.ts");
    expect(unfolded()).toEqual(["chats", "chat", "changes", "file"]);
    field.focus();
    answer("src/app.ts", "let a;");
    expect(one("[data-role=change-code]").textContent).toContain("let a;");
    count(FILES);
    answer("src/app.ts", "let b;");
    expect(one("[data-role=change-code]").textContent).toContain("let b;");
    expect(document.activeElement).toBe(field);
    expect(field.value).toBe("half typed");
  });

  it("S-CHG-2, S-CHG-8: the number follows the checkbox and the commit", () => {
    open("wide");
    count(FILES);
    const badge = (): string => part("changes", "column-strip").textContent;
    expect(badge()).toBe("2Changes");
    one("[data-role=changes-untracked]").click();
    expect(badge()).toBe("1Changes");
    count([], { recent: 1 });
    expect(badge()).toBe("!Changes");
  });

  it("UIPKG-9, VIEW-1: in a medium window the code takes the place of the files, a second press too", () => {
    open("medium");
    count(FILES);
    expect(unfolded()).toEqual(["chat", "changes"]);
    press("src/app.ts");
    expect(unfolded()).toEqual(["chat", "file"]);
    part("changes", "column-strip").click();
    expect(unfolded()).toEqual(["chat", "changes"]);
    press("src/app.ts");
    expect(unfolded()).toEqual(["chat", "file"]);
    media.set(WIDEST, true);
    expect(unfolded()).toContain("file");
    // Only a press unfolds it, not what comes later.
    one("[data-column=file] [data-role=column-fold]").click();
    count(FILES);
    expect(unfolded()).not.toContain("file");
  });

  it("VIEW-2: the service hears whether the files or the code are in sight", () => {
    open("wide");
    const fold = (column: string): void =>
      one(`[data-column=${column}] [data-role=column-fold]`).click();
    expect(watched()).toEqual([true]);
    count(FILES);
    press("src/app.ts");
    fold("changes");
    fold("chats");
    expect(watched()).toEqual([true]);
    fold("file");
    expect(watched()).toEqual([true, false]);
    part("changes", "column-strip").click();
    expect(watched()).toEqual([true, false, true]);

    const seen = vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
    document.dispatchEvent(new Event("visibilitychange"));
    expect(watched()).toEqual([true, false, true, false]);
    seen.mockRestore();
    document.dispatchEvent(new Event("visibilitychange"));
    expect(watched()).toHaveLength(5);
    // In the narrow window they are not open yet.
    media.set(WIDEST, false);
    media.set(WIDE, false);
    expect(watched().at(-1)).toBe(false);
  });

  /** Which of the three stands under the title of the chat in a narrow window. */
  const inPlace = (): (string | undefined)[] =>
    [...root.querySelectorAll<HTMLElement>("cd-conversation, cd-changes, cd-change")]
      .filter((widget) => !widget.closest("[hidden]"))
      .map((widget) => widget.dataset["widget"]);
  const role = (name: string): HTMLElement => one(`[data-role=${name}]`);
  const chat = (id: string, state: SessionSummary["state"]): SessionSummary => ({
    ...{ session_id: id, title: id, created_at: "2026-12-30T10:00:00Z", state, mode_id: "ask" },
    ...{ last_turn_at: "2026-12-30T10:00:00Z", pinned: false, archived: false, can_fork: false },
  });
  /** Only an open panel asks for the list. */
  const openPanel = (): void => {
    role("changes-button").click();
    count(FILES);
  };

  it("S-CHG-7, VIEW-1, VIEW-8: on a phone the owner goes from the chat to a file and back", () => {
    open("narrow");
    const button = role("changes-button");
    expect(button.textContent).toBe("Changes!");
    expect(role("changes-count").hidden && role("changes-sign").hidden).toBe(true);
    expect(button.hasAttribute("aria-label")).toBe(false);
    count(FILES);
    expect(role("changes-count").textContent).toBe("2");
    expect(button.ariaLabel).toBe("Changes: 2 files");
    expect([inPlace(), button.ariaExpanded]).toEqual([["conversation"], "false"]);

    const scroller = role("history");
    scroller.scrollTop = 300;
    button.click();
    list(FILES);
    expect([inPlace(), button.ariaExpanded]).toEqual([["changes"], "true"]);
    expect(role("changes-to-files").hidden).toBe(true);
    expect(one("cd-changes").firstElementChild).toBe(role("changes-head"));
    scroller.scrollTop = 0;
    role("changes-tree").scrollTop = 40;

    root.querySelector<HTMLElement>("[data-role=changes-file]")?.focus();
    press("src/app.ts");
    answer("src/app.ts", "let a;");
    expect(inPlace()).toEqual(["change"]);
    expect(one("cd-change").firstElementChild).toBe(role("changes-head"));
    expect(document.activeElement).toBe(role("changes-to-files"));
    role("changes-tree").scrollTop = 0;
    role("changes-to-files").click();
    expect(inPlace()).toEqual(["changes"]);
    expect(role("changes-tree").scrollTop).toBe(40);
    expect(document.activeElement?.getAttribute("role")).toBe("treeitem");

    press("src/app.ts");
    role("changes-back").click();
    expect(inPlace()).toEqual(["conversation"]);
    expect(scroller.scrollTop).toBe(300);
    expect(document.activeElement).toBe(button);
    // It opens again where the owner was, and the same button closes it.
    button.click();
    expect(inPlace()).toEqual(["change"]);
    button.click();
    expect(inPlace()).toEqual(["conversation"]);
  });

  it("VIEW-6: the button carries the sign of recent changes, without files too", () => {
    open("narrow");
    count([], { recent: 1 });
    expect(role("changes-sign").hidden).toBe(false);
    expect(role("changes-count").hidden).toBe(true);
    expect(role("changes-button").title).toMatch(/^Changes: rules of git/);
  });

  it("S-CHG-7, VIEW-8: the panel stays while the owner writes, and says that the chat waits", () => {
    open("narrow");
    connection.chats.update(chat("s1", "answering"));
    connection.chats.update(chat("s2", "waiting"));
    connection.chats.show("s1");
    openPanel();
    expect(role("changes-waiting").textContent).toBe("");
    connection.change({ entries: [{ kind: "user", text: "sent" }] });
    connection.chats.update(chat("s1", "waiting"));
    expect(inPlace()).toEqual(["changes"]);
    expect(role("changes-waiting").textContent).toBe("The chat is waiting for your answer.");
    press("src/app.ts");
    expect(one("cd-change").contains(role("changes-waiting"))).toBe(true);
    expect(one("cd-composer").closest("[hidden]")).toBeNull();
    connection.chats.update(chat("s1", "answering"));
    expect(role("changes-waiting").textContent).toBe("");
  });

  it("VIEW-8: another chat, a new one and the pairing screen close the panel", () => {
    open("narrow");
    count(FILES);
    const button = role("changes-button");
    button.click();
    connection.change({ visit: 1 });
    expect(inPlace()).toEqual(["conversation"]);
    connection.change({ visit: 1, entries: [{ kind: "user", text: "a" }] });
    button.click();
    connection.change({ state: "revoked" });
    connection.change({ state: "connected" });
    expect(inPlace()).toEqual(["conversation"]);
  });

  it("VIEW-2: the service hears whether the panel is open", () => {
    open("narrow");
    count(FILES);
    expect(watched()).toEqual([]);
    role("changes-button").click();
    press("src/app.ts");
    expect(watched()).toEqual([true]);
    role("changes-back").click();
    expect(watched()).toEqual([true, false]);
  });

  it("VIEW-8, PAGE-4: what the panel hid is in the columns of a wider window, and it stays open", () => {
    open("narrow");
    openPanel();
    press("src/app.ts");
    media.set(WIDE, true);
    expect(inPlace()).toEqual(["conversation", "change"]);
    expect(root.querySelector("[data-role=changes-head]")).toBeNull();
    media.set(WIDEST, true);
    press("src/app.ts");
    expect(inPlace()).toEqual(["conversation", "changes", "change"]);
    media.set(WIDEST, false);
    media.set(WIDE, false);
    expect(inPlace()).toEqual(["conversation"]);
  });

  it("VIEW-1: without the files in the layout there is no button, and without the code the files stay", () => {
    const layout = (...widgets: ("changes" | "change")[]): Layout => ({
      format: 1,
      variants: [
        {
          root: {
            region: "app",
            slots: [{ slot: "main", widgets: ["changes-button", "conversation", ...widgets] }],
          },
        },
      ],
    });
    connection.changes.connected();
    mount(layout("change"));
    count(FILES);
    expect(role("changes-button").hidden).toBe(true);
    expect(inPlace()).toEqual(["conversation"]);
    connection.changes.watch(true);
    list(FILES);
    connection.changes.choose("src/app.ts");
    expect(inPlace()).toEqual(["change"]);
    expect(role("changes-to-files").hidden).toBe(true);

    root.replaceChildren();
    mount(layout("changes"));
    openPanel();
    press("src/app.ts");
    expect(inPlace()).toEqual(["changes"]);
  });
});
