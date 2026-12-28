import { beforeEach, describe, expect, it } from "vitest";
import { ChatRegistry, type Conversation } from "@crawdad/shared";
import type { ChatConnection } from "../widgets/widget";
import { BUILTIN_LAYOUT } from "./builtin";
import type { Layout } from "./format";
import { mountPage } from "./mount";

/** A connection whose conversation the test sets. */
class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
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

  it("PAGE-2: sets the window title even without the title widget", () => {
    document.title = "";
    mount({ format: 1, variants: [{ root: { region: "app", slots: [] } }] });
    expect(document.title).toBe("Crawdad (desktop)");
  });
});
