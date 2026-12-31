import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  textsOf,
  type AnswerItem,
  type Conversation,
  type ConversationEntry,
  type Mode,
  type ToolCallItem,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

const yes = (): boolean => true;

/** Plays the connection: the page only listens to it, and its answers to requests are recorded. */
class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  readonly answers: string[] = [];
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: false,
    markdownVersion: "1.0",
  };
  private readonly listeners = new Set<(conversation: Conversation) => void>();
  readonly start = (): void => {};
  readonly send = yes;
  readonly stop = yes;
  readonly setMode = yes;
  readonly setNewChatMode = yes;
  readonly giveTrust = yes;
  readonly askAgain = yes;
  readonly renameChat = yes;
  readonly pinChat = yes;
  readonly archiveChat = yes;
  readonly deleteChat = yes;
  readonly newChat = yes;
  readonly openChat = yes;
  readonly loadOlder = yes;

  answer(requestId: string, optionId: string): boolean {
    this.answers.push(`${requestId} ${optionId}`);
    return true;
  }
  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  /** Tells of a change; like the real one, it hands out new objects every time. */
  change(update: Partial<Conversation>): void {
    this.conversation = structuredClone({ ...this.conversation, ...update });
    for (const listener of this.listeners) listener(this.conversation);
  }
}

type Agent = Extract<ConversationEntry, { kind: "agent" }>;

const user = (text: string): ConversationEntry => ({ kind: "user", text });
const agent = (id: string, text: string, more: Partial<Agent> = {}): Agent => ({
  kind: "agent",
  id,
  text,
  items: [],
  complete: false,
  ...more,
});
const tool = (toolId: string, status: "running" | "done" = "done"): ToolCallItem => ({
  kind: "tool",
  toolId,
  toolKind: "read",
  title: `Read ${toolId}`,
  status,
});
const request = (requestId: string, more: object = {}): AnswerItem => ({
  kind: "request",
  requestId,
  toolKind: "execute",
  title: "Run",
  details: "ls",
  options: [
    { id: "allow", label: "Allow", kind: "allow_once" },
    { id: "free", label: "Allow all", kind: "allow_always", mode_id: "free" },
  ],
  state: "open",
  ...more,
});

let connection: FakeConnection;
let root: HTMLElement;
let list: HTMLElement;

const show = (...entries: ConversationEntry[]): void => connection.change({ entries });
const all = (selector: string): HTMLElement[] => [...list.querySelectorAll<HTMLElement>(selector)];
function one(selector: string): HTMLElement {
  const [found, ...others] = all(selector);
  if (!found || others.length > 0) throw new Error(`${others.length + 1} or no ${selector}`);
  return found;
}

/** The elements that a change took off the page, even for a moment. */
function removedBy(change: () => void): Node[] {
  const observer = new MutationObserver(() => {});
  observer.observe(list, { childList: true, subtree: true });
  change();
  const removed = observer.takeRecords().flatMap((record) => [...record.removedNodes]);
  observer.disconnect();
  return removed;
}

beforeEach(() => {
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  mountPage(root, BUILTIN_LAYOUT, { connection, buttonPauseMs: 0, reload: () => {} });
  list = root.querySelector('[data-role="messages"]') as HTMLElement;
});
afterEach(() => document.body.replaceChildren());

describe("what stays on the page while an answer grows", () => {
  it("UI-49: the entries before it, and its finished blocks, are never taken off", () => {
    const start = "# Plan\n\nfirst\n\n```\na\n```\n\nsec";
    show(
      user("**hi**"),
      agent("m0", "old\n\n> quoted", { stopped: true }),
      user("again"),
      agent("m1", start),
    );
    const kept = all("li[data-kind], h1, blockquote, pre, strong").concat(all("p").slice(0, -1));

    const removed = removedBy(() => {
      show(
        user("**hi**"),
        agent("m0", "old\n\n> quoted", { stopped: true }),
        user("again"),
        agent("m1", `${start}ond`),
      );
    });

    // Only the paragraph that grew is built anew.
    expect(removed.map((node) => node.textContent)).toEqual(["sec"]);
    expect(kept.every((element) => element.isConnected)).toBe(true);
    expect(all("p").at(-1)?.textContent).toBe("second");
  });

  it("UI-49: the items of a list and the blocks of a quote stay, and the last ones grow", () => {
    show(agent("m1", "- one\n- two\n\n  > a\n  >\n  > b"));
    const items = all("li[data-kind] li");
    const [, , a] = all("p");

    const removed = removedBy(() =>
      show(agent("m1", "- one\n- two\n\n  > a\n  >\n  > b c\n- three")),
    );

    expect(removed.map((node) => node.textContent)).toEqual(["b"]);
    expect(all("li[data-kind] li").slice(0, 2)).toEqual(items);
    expect(a?.isConnected).toBe(true);
    expect(one("blockquote").textContent).toBe("ab c");
    expect(one("ul").textContent).toBe("onetwoab cthree");
  });

  it("UI-49: a list that becomes shorter or another list shows what the text says", () => {
    show(agent("m1", "- a\n- b"));
    show(agent("m1", "- a"));
    expect(one("ul").textContent).toBe("a");
    show(agent("m1", "2. a"));
    expect(all("ul")).toHaveLength(0);
    expect(one("ol").getAttribute("start")).toBe("2");
    show(agent("m1", "3. a"));
    expect(one("ol").getAttribute("start")).toBe("3");
    show(agent("m1", "1. a"));
    show(agent("m1", "- a"));
    expect(all("ol")).toHaveLength(0);
  });

  it("UI-49: a block of code that grows keeps its elements and what is selected in it", () => {
    show(agent("m1", "```\none two"));
    const code = one("code");
    const text = code.firstChild as Text;
    getSelection()?.setBaseAndExtent(text, 0, text, 3);

    const removed = removedBy(() => show(agent("m1", "```\none two\nthree\n```\n")));

    expect(removed).toEqual([]);
    expect(one("code")).toBe(code);
    expect(code.textContent).toBe("one two\nthree");
    expect(getSelection()?.toString()).toBe("one");

    // A closing fence is code until all of it has come.
    show(agent("m2", "```\na"));
    const other = one("code");
    show(agent("m2", "```\na\n``"));
    expect(other.textContent).toBe("a\n``");
    show(agent("m2", "```\na\n```"));
    expect(one("code")).toBe(other);
    expect(other.textContent).toBe("a");
  });

  it("UI-47, UI-49: Copy keeps the focus while the answer goes on, and ends with the answer", () => {
    show(agent("m1", "```\na\u200b\n\n```\n\nb"));
    const button = one("[data-role=code-copy]");
    button.focus();
    expect(removedBy(() => show(agent("m1", "```\na\u200b\n\n```\n\nb\n\nc")))).toEqual([]);
    expect(document.activeElement).toBe(button);

    show(agent("m2", "```\na"));
    expect((one("[data-role=code-copy]") as HTMLButtonElement).disabled).toBe(true);
    show(agent("m2", "```\na", { stopped: true }));
    expect(one("[data-role=code-copy]").firstChild?.textContent).toBe(
      "Copy 1 line of incomplete code",
    );
    show(agent("m3", "```\na", { complete: true }));
    expect(one("[data-role=code-copy]").firstChild?.textContent).toBe("Copy 1 line");
    show(user("```\na"));
    expect(one("[data-role=code-copy]").firstChild?.textContent).toBe("Copy 1 line");
  });

  it("UI-49: a text that got a beginning has new blocks, so no state passes to another block", () => {
    show(agent("m1", "```\na\n```\n"));
    const block = one("[data-role=code-block]");
    show(agent("m1", "```\nb\n```\n\n```\na\n```\n"));
    expect(all("[data-role=code-block]")).not.toContain(block);
  });

  it("UI-39, UI-49: the button of a request keeps the focus, and presses once", () => {
    show(agent("m1", "a", { items: [tool("t1"), request("r1")] }));
    const button = one('[data-option="allow"]') as HTMLButtonElement;
    button.focus();

    const removed = removedBy(() => {
      show(
        agent("m1", "a", {
          items: [tool("t1"), request("r1"), { ...tool("t2", "running"), offset: 1 }],
        }),
      );
      show(
        agent("m1", "a\n\nb", { items: [tool("t1"), request("r1"), { ...tool("t2"), offset: 1 }] }),
      );
    });

    expect(
      removed.filter((node) => node instanceof HTMLElement).map((node) => node.textContent),
    ).toEqual(["Read t2 — running"]);
    expect(document.activeElement).toBe(button);
    button.click();
    expect(connection.answers).toEqual(["r1 allow"]);
  });

  it("UI-13, UI-15, UI-49: what a request and the end of an answer change is shown", () => {
    show(agent("m1", "a", { items: [request("r1")] }));
    show(
      agent("m1", "a", {
        items: [request("r1", { state: "chosen", chosenOptionId: "allow" })],
        complete: true,
        stopped: true,
      }),
    );
    expect(one("[data-chosen]").textContent).toBe("Allow");
    const entry = one("[data-kind=agent]");
    expect(entry.hasAttribute("data-stopped")).toBe(true);
    expect(entry.hasAttribute("data-pending")).toBe(false);
    expect(entry.lastElementChild?.textContent).toBe("Stopped");

    show(agent("m1", "a", { interrupted: true }));
    expect(entry.hasAttribute("data-stopped")).toBe(false);
    expect(entry.lastElementChild?.textContent).toBe("Interrupted");

    show(agent("m1", "a"));
    expect(entry.hasAttribute("data-interrupted")).toBe(false);
    expect(entry.hasAttribute("data-pending")).toBe(true);
    expect(entry.textContent).toBe("a");
  });
});

describe("an answer whose beginning is not here", () => {
  const LOADING = "Loading the beginning of this answer…";

  it("UI-50: a line is in place of its text, and its tool calls and requests are shown", () => {
    const items = [tool("t1"), request("r1")];
    show(agent("m1", "```\nhalf", { items, beginningMissing: true }));
    expect(one("[data-role=answer-loading]").textContent).toBe(LOADING);
    expect(all("li pre code")).toHaveLength(0);
    expect(one("li").textContent).not.toContain("half");
    expect(all("[data-role=tool], [data-role=request]")).toHaveLength(2);

    show(user("q"), agent("m1", "a\n\n```\nhalf\n```\n", { items }));
    expect(all("[data-role=answer-loading]")).toHaveLength(0);
    expect(one("li pre code").textContent).toBe("half");
  });

  it("UI-50: the whole text has the end of the answer after it", () => {
    show(agent("m1", "b", { beginningMissing: true, stopped: true, complete: true }));
    expect(one("li").textContent).toBe(`${LOADING} Stopped`);
    show(agent("m1", "ab", { stopped: true, complete: true }));
    expect(one("li").textContent).toBe("ab Stopped");
  });
});

describe("what is drawn again", () => {
  it("UI-25, UI-49: a page before puts only its entries on the page, above the others", () => {
    show(user("yes"), agent("m1", "```\na\n```\n"));
    const [first, second] = all("li[data-kind]");

    const removed = removedBy(() => {
      show(user("yes"), agent("m0", "older"), user("yes"), agent("m1", "```\na\n```\n"));
    });

    expect(removed).toEqual([]);
    // The older of two equal texts is a new element, not the one that was here.
    expect(all("li[data-kind]").slice(2)).toEqual([first, second]);
  });

  it("MD-20, UI-49: another version of the dialect shows every text anew", () => {
    show(user("**a**"), agent("m1", "**b**"));
    connection.change({ markdownVersion: "2.0" });
    expect(all("strong")).toHaveLength(0);
    expect(all("li[data-kind]").map((item) => item.textContent)).toEqual(["**a**", "**b**"]);

    connection.change({ markdownVersion: "1.0" });
    expect(all("strong").map((element) => element.textContent)).toEqual(["a", "b"]);
  });

  it("UI-29, UI-31, UI-49: the modes and the question about a free mode change only the request", () => {
    const mode = (label: string): Mode => ({
      id: "free",
      label,
      description: "Runs commands.",
      unasked: ["change_command"],
      decides: "owner",
      bounded_by: "os_sandbox",
      safe: false,
      hides_paths: true,
      available: true,
    });
    const modes = (label: string) => ({
      modes: [mode(label)],
      current: mode(label),
      newChat: mode(label),
    });
    connection.change({
      mode: modes("Free"),
      entries: [agent("m1", "a\n\nb", { items: [request("r1")] })],
    });
    const paragraphs = all("li[data-kind=agent] p:not([data-role])");
    expect(one("[data-role=option-mode]").textContent).toContain("Mode: Free");

    connection.change({ mode: modes("Freer") });
    expect(one("[data-role=option-mode]").textContent).toContain("Mode: Freer");

    one('[data-option="free"]').click();
    expect(connection.answers).toEqual([]);
    expect(one("[data-role=mode-confirm-title]").textContent).toBe("Switch to Freer?");
    one("[data-role=mode-confirm-no]").click();
    expect(all("[data-role=mode-confirm]")).toHaveLength(0);

    one('[data-option="free"]').click();
    one("[data-role=mode-confirm-yes]").click();
    expect(connection.answers).toEqual(["r1 free"]);
    expect(all("li[data-kind=agent] p:not([data-role])")).toEqual(paragraphs);
  });

  it("UI-22, UI-49: nothing of a chat stays when another one is shown, not even for an equal text", () => {
    show(user("a"), agent("m1", "b"));
    const before = all("li[data-kind]");
    connection.change({ visit: 1, entries: [user("a"), agent("m1", "b")] });
    expect(all("li[data-kind]")).toHaveLength(2);
    expect(before.some((element) => element.isConnected)).toBe(false);
  });

  it("PIC-7, PIC-20: the pictures of the owner stay when the agent turns out not to have seen them", () => {
    const pictures = [{ address: "/pictures/s1/1", width: 40, height: 30 }];
    show({ kind: "user", text: "look", pictures });
    const image = one("img");
    expect(all("[data-role=pictures-unseen]")).toHaveLength(0);

    show({ kind: "user", text: "look", pictures, unseen: true }, agent("m1", "a"));
    expect(one("img")).toBe(image);
    expect(one("[data-role=pictures-unseen]").textContent).toBe(
      "The agent has not seen this picture",
    );
    show({ kind: "user", text: "look", pictures, unseen: true }, agent("m1", "ab"));
    expect(one("[data-role=pictures-unseen]").isConnected).toBe(true);
  });

  it("MD-21, UI-49: two equal texts of the owner do not share elements", () => {
    show(user("**yes**"), agent("m1", "a"), user("**yes**"));
    expect(all("strong").map((element) => element.textContent)).toEqual(["yes", "yes"]);
  });
});

describe("S-UI-11: ordered answer segments", () => {
  it("UI-3, UI-49: keeps each block without an author label when an action follows", () => {
    const before = "```\nfirst";
    show(agent("m", before));
    const block = one("pre");
    const call = { ...tool("t"), offset: before.length };
    show(agent("m", before + "**after**", { items: [call] }));
    expect(one("pre")).toBe(block);
    expect(one("[data-intermediate]").contains(block)).toBe(true);
    expect(one("strong").textContent).toBe("after");
    expect(all("[data-role=kind-label]")).toHaveLength(0);
    expect(one("li").textContent).toMatch(/first.*after.*Read t/s);
  });

  it("UI-14: keeps one disclosure at the end as the current command changes", () => {
    const first = { ...tool("first"), offset: 1 };
    const second = { ...tool("second", "running"), offset: 2 };
    show(agent("m", "abc", { items: [first, second, request("r")] }));
    const group = one("details") as HTMLDetailsElement;
    expect(group.open).toBe(false);
    expect(one("li").lastElementChild).toBe(group);
    expect(group.contains(one("[data-role=request]"))).toBe(false);
    const summary = one("summary");
    const icon = one("summary > svg");
    expect(summary.firstChild).toBe(icon);
    expect(icon.getAttribute("aria-hidden")).toBe("true");
    expect(summary.textContent).toBe("Reading files");
    expect(all("details > [data-role=tool]")).toHaveLength(2);
    expect(summary.hasAttribute("data-running")).toBe(true);
    summary.click();
    expect(group.open).toBe(true);
    const items = [first, { ...tool("second"), offset: 2 }];
    show(agent("m", "abc", { items, complete: true }));
    expect(one("summary")).toBe(summary);
    expect(summary.firstChild).toBe(icon);
    expect(summary.textContent).toBe("Explored the project in 2 commands");
    expect(group.open).toBe(true);
    expect(all("details > [data-role=tool]").map((line) => line.textContent)).toEqual([
      "Read first — done",
      "Read second — done",
    ]);
    show();
    show(agent("m", "abc", { items, complete: true }));
    expect(one("details").hasAttribute("open")).toBe(false);
    expect(one("summary").textContent).toBe("Explored the project in 2 commands");
  });

  it.each([
    ["/bin/bash -lc 'ls -la'", "Listing files", "Listed files"],
    ["/bin/bash -lc 'git log -5 --stat'", "Checking commit history", "Checked commit history"],
    ["git status", "Checking changes", "Checked changes"],
    ["rg hello", "Searching files", "Searched files"],
    ["cat README.md", "Reading files", "Read files"],
    ["pnpm test", "Running tests", "Ran tests"],
    ["ls && other", "Running a command", "Ran a command"],
  ])("UI-14: describes %s and keeps its title inside the list", (title, active, done) => {
    const call = { ...tool("t", "running"), toolKind: "execute" as const, title };
    show(agent("m", "", { items: [call] }));
    expect(one("summary").textContent).toBe(active);
    expect(one("details > [data-role=tool]").textContent).toContain(title);
    show(agent("m", "", { items: [{ ...call, status: "done" }], complete: true }));
    expect(one("summary").textContent).toBe(done);
  });

  it("UI-14, LANG-14: describes the current action and the result in Russian", () => {
    connection = new FakeConnection();
    mountPage(root, BUILTIN_LAYOUT, { connection, texts: textsOf("ru"), reload: () => {} });
    list = root.querySelector('[data-role="messages"]') as HTMLElement;
    const first = { ...tool("one"), toolKind: "execute" as const, title: "/bin/bash -lc 'ls -la'" };
    const second = {
      ...tool("two"),
      toolKind: "execute" as const,
      title: "/bin/bash -lc 'git log -5 --stat'",
    };
    show(agent("m", "a", { items: [{ ...first, status: "running" }] }));
    expect(one("summary").textContent).toBe("Просматриваю список файлов");
    show(agent("m", "ab", { items: [first, { ...second, status: "running" }] }));
    expect(one("summary").textContent).toBe("Изучаю историю коммитов");
    show(agent("m", "abc", { items: [first, second], complete: true }));
    expect(one("summary").textContent).toBe("Изучение проекта · 2 команды");
    expect(one("summary").lang).toBe("ru");
    expect(all("[data-role=kind-label]")).toHaveLength(0);
  });

  it("UI-14: follows concurrent calls and stops showing activity on interruption", () => {
    const first = { ...tool("one", "running"), toolKind: "edit" as const };
    show(agent("m", "", { items: [first, tool("two", "running")] }));
    expect(one("summary").textContent).toBe("Reading files");
    const items = [first, tool("two")];
    show(agent("m", "", { items }));
    expect(one("summary").textContent).toBe("Editing files");
    show(agent("m", "", { items, interrupted: true }));
    expect(one("summary").hasAttribute("data-running")).toBe(false);
    expect(one("summary").textContent).toBe("2 commands — unfinished");
    expect(one('[data-status="unfinished"]').textContent).toBe("Read one — unfinished");
  });

  it("UI-3, UI-33: restores the final text when only actions follow", () => {
    const items: AnswerItem[] = [
      { kind: "notice", notice: "mode_reset", mode: "Ask", offset: 1 },
      { ...request("r"), offset: 2 },
    ];
    show(agent("m", "ab", { items }));
    expect(all("[data-intermediate]")).toHaveLength(2);
    expect(one("li").textContent).toMatch(/aNotice.*Ask.*bDetails/s);
    show(agent("m", "ab", { items, complete: true }));
    expect(one("[data-intermediate]").textContent).toBe("a");
  });

  it("PIC-28, MD-22, UI-49: a picture takes the place of its image and is not loaded again as the answer grows", () => {
    const image = "Here it is:\n![Login page](/tmp/shot.png)";
    const picture = { address: "/pictures/s1/p1", width: 40, height: 30 };
    const pictures = [{ place: 1, source: "/tmp/shot.png", picture }];
    show(agent("m", image));
    expect(all("img")).toHaveLength(0);
    expect(one("li").textContent).toContain("![Login page](/tmp/shot.png)");

    show(agent("m", image, { pictures }));
    const shown = one("img");
    expect(shown.getAttribute("src")).toBe("/pictures/s1/p1");
    expect(one("li").textContent).not.toContain("shot.png");
    const button = one('[data-role="picture"]');
    button.focus();
    const requests = vi.spyOn(HTMLImageElement.prototype, "src", "set");
    show(agent("m", `${image}\nThe button`, { pictures }));
    show(agent("m", `${image}\nThe button is right.\n\nMore`, { pictures, complete: true }));

    expect(one("img")).toBe(shown);
    expect(document.activeElement).toBe(button);
    expect(requests).not.toHaveBeenCalled();
    requests.mockRestore();
    expect(one("li").textContent).toContain("The button is right.");
  });

  it("UI-49: a picture in an emphasis keeps the focus as the answer grows", () => {
    const picture = { address: "/pictures/s1/p1", width: 40, height: 30 };
    const pictures = [{ place: 1, source: "/a.png", picture }];
    show(agent("m", "**![a](/a.png)** The", { pictures }));
    const button = one('[data-role="picture"]');
    button.focus();
    show(agent("m", "**![a](/a.png)** The button", { pictures }));
    expect(document.activeElement).toBe(button);
  });

  it("PIC-28: a reason stands under the image, or alone for a picture without a place", () => {
    show(
      agent("m", "![a](/a.png)", {
        items: [
          { kind: "picture", problem: "no_space" },
          { kind: "picture", picture: { address: "/pictures/s1/p2", width: 40, height: 30 } },
        ],
        pictures: [{ place: 1, source: "/a.png", problem: "missing" }],
      }),
    );

    expect(all('[data-role="picture-problem"]').map((line) => line.textContent)).toEqual([
      "Picture not shown: there is no more space for pictures of the agent",
      "Picture not shown: the file is not found or cannot be read",
    ]);
    expect(one("p").textContent).toMatch(/^!\[a\]\(\/a\.png\)Picture not shown/);
    one("img").dispatchEvent(new Event("error"));
    expect(one('[data-role="picture"]').getAttribute("aria-label")).toBe("Picture");
  });

  it("MD-22: an image without a description that is shown already is the word of the page", () => {
    show(agent("m", "![](/a.png)", { pictures: [{ place: 1, source: "/a.png", shown: true }] }));
    expect(one("p").innerHTML).toBe('<span lang="en">Picture</span>');
  });

  it("MD-22: an image in a text of the owner stays text", () => {
    show(user("![a](/pictures/s1/p1)"));
    expect(all("img")).toHaveLength(0);
    expect(one("li").textContent).toContain("![a](/pictures/s1/p1)");
  });

  it("MD-15: counts the text of every segment together", () => {
    const first = "**a**";
    const items = [{ ...tool("t"), offset: first.length }];
    const text = first + "x".repeat(262144 - first.length);
    show(agent("m", text, { items }));
    expect(one("strong").textContent).toBe("a");
    show(agent("m", text + "x", { items }));
    expect(all("strong")).toHaveLength(0);
    expect(one("[data-intermediate]").textContent).toBe(first);
  });

  it("UI-39: loading earlier text preserves the focused request", () => {
    show(agent("m", "b", { items: [request("r")], beginningMissing: true }));
    const button = one('[data-option="allow"]');
    button.focus();
    show(agent("m", "ab", { items: [{ ...request("r"), offset: 1 }] }));
    expect(document.activeElement).toBe(button);
    expect(one("[data-intermediate]").textContent).toBe("a");
  });
});
