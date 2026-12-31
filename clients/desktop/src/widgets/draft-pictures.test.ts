import { afterEach, beforeEach, describe, expect, it } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type ConversationEntry,
  type MessagePicture,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import type { PictureRefusal, PreparedPicture } from "../pictures/prepare";
import type { PictureTools } from "../pictures/tools";
import type { ChatConnection } from "./widget";

const yes = (): boolean => true;

class FakeConnection implements ChatConnection {
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  readonly texts: string[] = [];
  readonly messages: Array<{ text: string; pictures: readonly MessagePicture[] }> = [];
  /** Ends the sending of the last message. */
  finish: (sent: boolean) => void = () => {};
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: false,
  };
  private readonly listeners = new Set<(conversation: Conversation) => void>();
  readonly start = (): void => {};
  readonly stop = yes;
  readonly answer = yes;
  readonly answerPairing = yes;
  readonly setMode = yes;
  readonly setNewChatMode = yes;
  readonly giveTrust = yes;
  readonly askAgain = yes;
  readonly openChat = yes;
  readonly loadOlder = yes;
  readonly renameChat = yes;
  readonly pinChat = yes;
  readonly archiveChat = yes;
  readonly deleteChat = yes;
  readonly newChat = yes;

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of [...this.listeners]) listener(this.conversation);
  }
  send(text: string): boolean {
    this.texts.push(text);
    return true;
  }
  sendWithPictures(text: string, pictures: readonly MessagePicture[]): Promise<boolean> {
    this.messages.push({ text, pictures });
    this.change({ canSend: false, sendingPictures: true });
    return new Promise((resolve) => (this.finish = resolve));
  }
}

const ready = (blob: Blob, more: Partial<PreparedPicture> = {}): PreparedPicture => ({
  blob,
  type: "image/png",
  width: 40,
  height: 30,
  reduced: false,
  ...more,
});

/** Prepares a picture when the test says so. */
class Tools implements PictureTools {
  readonly asked: File[] = [];
  readonly drawn: Array<[number, number]> = [];
  private readonly ends: Array<(result: PreparedPicture | PictureRefusal | "crash") => void> = [];

  prepare(file: Blob): Promise<PreparedPicture | PictureRefusal> {
    this.asked.push(file as File);
    return new Promise((resolve, reject) => {
      this.ends.push((result) => (result === "crash" ? reject(new Error()) : resolve(result)));
    });
  }
  draw(_blob: Blob, width: number, height: number): Promise<HTMLElement> {
    this.drawn.push([width, height]);
    return Promise.resolve(document.createElement("canvas"));
  }
  async end(...results: Array<PreparedPicture | PictureRefusal | "crash">): Promise<void> {
    for (const result of results) {
      this.ends.shift()?.(result);
      await settle();
    }
  }
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 0));
const file = (name: string): File => new File([name], name, { type: "image/png" });

let root: HTMLElement;
let connection: FakeConnection;
let tools: Tools;

const all = <T extends HTMLElement>(role: string): T[] => [
  ...root.querySelectorAll<T>(`[data-widget="composer"] [data-role="${role}"]`),
];
const field = () => root.querySelector("textarea") as HTMLTextAreaElement;
const send = () => root.querySelector('[data-role="chat"] [type="submit"]') as HTMLButtonElement;
const submit = () => root.querySelector<HTMLFormElement>('[data-role="chat"]')?.requestSubmit();
const line = () => all("draft-pictures-line")[0]?.textContent;
const dialog = () => all<HTMLDialogElement>("full-picture")[0] as HTMLDialogElement;

function paste(files: File[], text = ""): Event {
  const event = new Event("paste", { bubbles: true, cancelable: true });
  Object.assign(event, { clipboardData: { files, getData: () => text } });
  field().dispatchEvent(event);
  return event;
}
/** Puts ready pictures into the field. */
async function put(...pictures: PreparedPicture[]): Promise<void> {
  paste(pictures.map(({ blob }) => blob as File));
  await settle();
  await tools.end(...pictures);
}

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
    this.dispatchEvent(new Event("close"));
  };
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  tools = new Tools();
  mountPage(root, BUILTIN_LAYOUT, {
    connection,
    pictures: tools,
    buttonPauseMs: 0,
    reload: () => {},
  });
});
afterEach(() => document.body.replaceChildren());

describe("pasting pictures", () => {
  it("PIC-1, PIC-4: a pasted picture is prepared and shown in the field", async () => {
    field().value = "look";
    expect(paste([file("a")]).defaultPrevented).toBe(true);
    await settle();
    expect(line()).toBe("Preparing the pictures…");
    expect(send().disabled).toBe(true);
    submit();
    expect(connection.messages).toEqual([]);

    await tools.end(ready(file("a")));
    expect(line()).toBe("");
    expect(send().disabled).toBe(false);
    expect(all("draft-picture")).toHaveLength(1);
    expect(all("draft-picture")[0]?.querySelector("canvas")).not.toBeNull();
    expect(all("draft-picture-reduced")).toHaveLength(0);
    expect(field().value).toBe("look");
  });

  it("PIC-1: with a text in the clipboard, the text is pasted and no picture", async () => {
    expect(paste([file("a")], "cells").defaultPrevented).toBe(false);
    expect(paste([]).defaultPrevented).toBe(false);
    await settle();
    expect(tools.asked).toEqual([]);
  });

  it("PIC-1, PIC-18: takes ten pictures and says that it takes no more", async () => {
    await put(...Array.from({ length: 9 }, () => ready(file("a"))));
    paste([file("b"), file("c")]);
    await settle();
    await tools.end(ready(file("b")));
    expect(all("draft-picture")).toHaveLength(10);
    expect(tools.asked).toHaveLength(10);
    expect(line()).toBe("A message holds at most 10 pictures.");

    all("draft-picture-remove")[0]?.click();
    expect(line()).toBe("");
  });

  it.each([
    ["format", "Only PNG, JPEG and WebP pictures can be sent."],
    ["unreadable", "The picture is damaged and cannot be read."],
    ["too_large", "The picture has too many pixels. At most 50 megapixels can be taken."],
    ["altered", /^The browser changed the picture/],
    ["crash", /^The browser changed the picture/],
  ] as const)("PIC-2, PIC-3, PIC-5: says why it did not take one (%s)", async (why, words) => {
    await put(ready(file("a")));
    field().value = "look";
    paste([file("b"), file("c")]);
    await settle();
    await tools.end(why, ready(file("c")));
    expect(line()).toMatch(words);
    expect(all("draft-picture")).toHaveLength(2);
    expect(field().value).toBe("look");
    expect(send().disabled).toBe(false);
  });

  it("PIC-5: says the new size of a picture that was made smaller", async () => {
    await put(ready(file("a"), { width: 3840, height: 2160, reduced: true }));
    expect(all("draft-picture-reduced")[0]?.textContent).toBe("Reduced to 3840\u00a0×\u00a02160");
  });
});

describe("the pictures in the field", () => {
  it("PIC-4: they are in the frame of the field, above the text", async () => {
    await put(ready(file("a.png")));

    const frame = root.querySelector('[data-role="chat"]') as HTMLElement;
    const picture = all("draft-picture")[0] as HTMLElement;
    expect(frame.contains(picture)).toBe(true);
    const order = picture.compareDocumentPosition(field());
    expect(order & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(0);
  });

  it("PIC-4: a press beside the pictures goes to the text, one on a picture does not", async () => {
    await put(ready(file("a.png")));
    field().blur();

    all("draft-picture")[0]?.click();
    expect(document.activeElement).not.toBe(field());
    all("draft-pictures")[0]?.querySelector("ul")?.click();
    expect(document.activeElement).toBe(field());
  });

  it("PIC-4: each one can be taken out, and the focus stays among them", async () => {
    await put(ready(file("a")), ready(file("b")), ready(file("c")));
    const names = () => all("draft-picture-remove").map((b) => b.getAttribute("aria-label"));
    expect(names()).toEqual(["Remove picture 1", "Remove picture 2", "Remove picture 3"]);

    all("draft-picture-remove")[1]?.click();
    expect(names()).toEqual(["Remove picture 1", "Remove picture 2"]);
    expect(document.activeElement).toBe(all("draft-picture-remove")[1]);
    all("draft-picture-remove")[1]?.click();
    expect(document.activeElement).toBe(all("draft-picture-remove")[0]);
    all("draft-picture-remove")[0]?.click();
    expect(document.activeElement).toBe(field());
    submit();
    expect(connection.messages).toEqual([]);
  });

  it("PIC-4: opens the picture in the size it will be sent in", async () => {
    await put(ready(file("a"), { width: 3000, height: 2000 }));
    all("draft-picture")[0]?.click();
    await settle();
    expect(dialog().open).toBe(true);
    expect(dialog().querySelector("canvas")).not.toBeNull();
    expect(tools.drawn.at(-1)).toEqual([3000, 2000]);
  });

  it("PIC-6, UI-18: another chat leaves none, nor those that are being prepared", async () => {
    await put(ready(file("a")));
    all("draft-picture")[0]?.click();
    paste([file("b"), file("c")]);
    await settle();
    connection.change({ visit: 1 });
    expect(all("draft-picture")).toHaveLength(0);
    expect(send().disabled).toBe(false);

    await tools.end(ready(file("b")));
    expect(all("draft-picture")).toHaveLength(0);
    expect(dialog().open).toBe(false);
    // The third is not even begun.
    expect(tools.asked).toHaveLength(2);
    await put(ready(file("d")));
    expect(all("draft-picture")).toHaveLength(1);
  });

  it("UI-65: they stay when the chat is deleted", async () => {
    await put(ready(file("a")));
    connection.change({ visit: 1, afterDeleted: true });
    expect(all("draft-picture")).toHaveLength(1);
  });
});

describe("sending from the field", () => {
  it("PIC-6: a picture may go without a text; the field is emptied once the message is sent", async () => {
    const a = ready(file("a"));
    await put(a);
    submit();
    expect(connection.messages).toEqual([{ text: "", pictures: [a] }]);
    expect(line()).toBe("Sending the pictures…");
    expect(field().disabled).toBe(true);
    expect(field().placeholder).toBe("");
    expect(all<HTMLButtonElement>("draft-picture-remove")[0]?.disabled).toBe(true);

    connection.change({ sendingPictures: undefined } as unknown as Partial<Conversation>);
    connection.finish(true);
    await settle();
    expect(all("draft-picture")).toHaveLength(0);
    expect(line()).toBe("");
  });

  it("PIC-8: all of it stays when it was not sent", async () => {
    await put(ready(file("a")), ready(file("b")));
    field().value = " look ";
    submit();
    expect(connection.messages[0]?.text).toBe("look");
    const entries: ConversationEntry[] = [{ kind: "error", problem: "picture_full" }];
    connection.change({
      canSend: true,
      sendingPictures: undefined,
      entries,
    } as unknown as Partial<Conversation>);
    connection.finish(false);
    await settle();
    expect(field().value).toBe(" look ");
    expect(all("draft-picture")).toHaveLength(2);
    expect(all<HTMLButtonElement>("draft-picture-remove")[0]?.disabled).toBe(false);
    expect(root.querySelector('[data-kind="error"]')?.textContent).toContain(
      "The space for pictures is used up.",
    );
  });

  it("PIC-6: what was put into another chat meanwhile stays there", async () => {
    await put(ready(file("a")));
    submit();
    connection.change({ visit: 1, canSend: true, sendingPictures: undefined } as never);
    await put(ready(file("b")));
    field().value = "other";
    connection.finish(true);
    await settle();
    expect(field().value).toBe("other");
    expect(all("draft-picture")).toHaveLength(1);
  });

  it("PIC-8: a message that comes back brings its pictures, once", async () => {
    const back = { id: 1, text: "look", pictures: [ready(file("a")), ready(file("b"))] };
    connection.change({ returned: back });
    connection.change({ returned: back });
    expect(field().value).toBe("look");
    expect(all("draft-picture")).toHaveLength(2);
    submit();
    expect(connection.messages).toEqual([{ text: "look", pictures: back.pictures }]);
  });

  it("UI-6: a text alone is sent as before", () => {
    field().value = "hello";
    submit();
    expect(connection.texts).toEqual(["hello"]);
    expect(field().value).toBe("");
    submit();
    expect(connection.texts).toHaveLength(1);
  });
});
