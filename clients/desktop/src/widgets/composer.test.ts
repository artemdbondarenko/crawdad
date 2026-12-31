import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type SessionSummary,
  type SpeechResponse,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import { mountPage } from "../layout/mount";
import { Dictation } from "../voice/dictation";
import {
  MicrophoneError,
  type Microphone,
  type MicrophoneEvents,
  type MicrophoneFailure,
} from "../voice/microphone";
import { PAUSE_MS } from "./guard";
import type { ChatConnection } from "./widget";

class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly answerPairing = (): boolean => true;
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  readonly sent: string[] = [];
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
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of [...this.listeners]) listener(this.conversation);
  }
  send(text: string): boolean {
    this.sent.push(text);
    return true;
  }
  start(): void {}
  readonly stop = () => true;
  readonly answer = () => true;
  readonly setMode = () => true;
  readonly setNewChatMode = () => true;
  readonly giveTrust = () => true;
  readonly askAgain = () => true;
  readonly openChat = () => true;
  readonly loadOlder = () => true;
  readonly renameChat = () => true;
  readonly pinChat = () => true;
  readonly archiveChat = () => true;
  readonly deleteChat = () => true;
  readonly newChat = () => true;
}

const answer = (status: number, body: unknown = null): SpeechResponse => ({
  status,
  json: () => Promise.resolve(body),
});

let root: HTMLElement;
let connection: FakeConnection;
let requests: string[];
/** What the service answers to `POST` and `PUT`. */
let asked: Promise<SpeechResponse>;
let recognized: Promise<SpeechResponse>;
/** Why the browser gives no microphone. */
let refusal: MicrophoneFailure | undefined;
let opened: number;
let on: boolean;
let events: MicrophoneEvents | undefined;
let hearLevel: (level: number) => void;
/** What the wait for the first sound ends with. */
let firstSound: Promise<boolean>;

const microphone = {
  wait: (level: (level: number) => void) => {
    hearLevel = level;
    return firstSound;
  },
  record: (given: MicrophoneEvents) => {
    events = given;
  },
  finish: () => {
    on = false;
    return Promise.resolve(new ArrayBuffer(4));
  },
  discard: () => {
    on = false;
  },
} as unknown as Microphone;

beforeEach(() => {
  vi.useFakeTimers();
  root = document.createElement("div");
  document.body.replaceChildren(root);
  connection = new FakeConnection();
  requests = [];
  asked = Promise.resolve(answer(204));
  recognized = Promise.resolve(answer(200, { text: "Then rebase the branch onto main." }));
  refusal = undefined;
  firstSound = Promise.resolve(true);
  opened = 0;
  on = false;
  events = undefined;
  const dictation = new Dictation(connection, {
    fetch: (url, { method }) => {
      requests.push(`${method} ${url.replace(/[0-9a-f]{32}$/, "<id>")}`);
      if (method === "POST") return asked;
      return method === "PUT" ? recognized : Promise.resolve(answer(204));
    },
    open: () => {
      opened++;
      if (refusal) return Promise.reject(new MicrophoneError(refusal));
      on = true;
      return Promise.resolve(microphone);
    },
  });
  mountPage(root, BUILTIN_LAYOUT, { connection, dictation, reload: () => {} });
  vi.advanceTimersByTime(PAUSE_MS + 50);
});
afterEach(() => {
  vi.useRealTimers();
  root.remove();
});

function role<T extends HTMLElement = HTMLElement>(name: string): T {
  const element = root.querySelector<T>(`[data-role="${name}"]`);
  if (!element) throw new Error(`No ${name}`);
  return element;
}
const field = () => role("chat").querySelector("textarea") as HTMLTextAreaElement;
const send = () => role("chat").querySelector('button[type="submit"]') as HTMLButtonElement;
const voice = () => role<HTMLButtonElement>("voice");
const cancel = () => role<HTMLButtonElement>("voice-cancel");
const line = () => role("voice-status");
/** The line as the owner reads it; empty when it is not there. */
const said = () => (line().hidden ? "" : (line().firstChild?.textContent ?? ""));
const marked = () => [...role("dictated").querySelectorAll("mark")].map((mark) => mark.textContent);

/** Lets answers arrive and the pause of the buttons pass. */
const wait = (ms = PAUSE_MS + 50) => vi.advanceTimersByTimeAsync(ms);

async function press(button: HTMLButtonElement): Promise<void> {
  button.click();
  await wait();
}

function type(text: string): void {
  field().value = text;
  field().dispatchEvent(new Event("input"));
}

const ctrlEnter = () =>
  field().dispatchEvent(
    new KeyboardEvent("keydown", { key: "Enter", ctrlKey: true, cancelable: true }),
  );

describe("dictating a message", () => {
  it("S-VOICE-1, VOICE-1, VOICE-3, VOICE-10, VOICE-12: speaks, checks, corrects and sends", async () => {
    type("First run the tests.");
    expect(voice().dataset["voiceState"]).toBe("off");
    expect(voice().title).toBe("Dictate");

    await press(voice());
    expect(on).toBe(true);
    expect(voice().dataset["voiceState"]).toBe("recording");
    expect(voice().getAttribute("aria-label")).toBe("Finish the recording");
    expect(line().dataset["voiceKind"]).toBe("recording");
    events?.recorded(12.3);
    expect(line().textContent).toBe("Microphone on0:12Cancel");

    await press(voice());
    expect(on).toBe(false);
    expect(field().value).toBe("First run the tests. Then rebase the branch onto main.");
    expect(marked()).toEqual(["Then rebase the branch onto main."]);
    expect(said()).toBe("Check the text before you send it.");
    expect(line().dataset["voiceKind"]).toBe("check");
    expect(cancel().hidden).toBe(true);
    expect(connection.sent).toEqual([]);

    type("First run the tests. Then rebase the branch onto dev.");
    expect(marked()).toEqual([]);
    expect(said()).toBe("");

    await press(send());
    expect(connection.sent).toEqual(["First run the tests. Then rebase the branch onto dev."]);
  });

  it("VOICE-12: sending the text as it is takes the mark and the line away", async () => {
    await press(voice());
    await press(voice());
    await press(send());

    expect(connection.sent).toEqual(["Then rebase the branch onto main."]);
    expect(field().value).toBe("");
    expect(role("dictated").hidden).toBe(true);
    expect(said()).toBe("");
  });

  it("VOICE-11: Send and Ctrl+Enter do nothing until the text is there", async () => {
    let give: (value: SpeechResponse) => void = () => {};
    recognized = new Promise((resolve) => (give = resolve));
    type("typed");
    await press(voice());
    expect(send().disabled).toBe(true);
    ctrlEnter();
    await press(voice());
    expect(said()).toBe("Recognizing\u2026");
    expect(send().disabled).toBe(true);
    ctrlEnter();
    expect(connection.sent).toEqual([]);

    give(answer(200, { text: "And this." }));
    await wait();
    expect(send().disabled).toBe(false);
    ctrlEnter();
    expect(connection.sent).toEqual(["typed And this."]);
  });

  it("VOICE-1, VOICE-3: is disabled with the field, but ends a recording also then", async () => {
    connection.change({ canSend: false });
    expect(voice().disabled).toBe(true);
    connection.change({ canSend: true });
    await wait();
    await press(voice());

    connection.change({ canSend: false, canStop: true });
    expect(field().disabled).toBe(true);
    expect(voice().disabled).toBe(false);
    await press(voice());

    expect(field().value).toBe("Then rebase the branch onto main.");
    expect(voice().disabled).toBe(true);
  });

  it("VOICE-7: a screen reader hears of the microphone and of the end, not of every second", async () => {
    await press(voice());
    const live = line().querySelector('[role="status"]') as HTMLElement;
    const heard = vi.fn();
    const observer = new MutationObserver(heard);
    observer.observe(live, { childList: true, characterData: true, subtree: true });

    for (let second = 1; second < 270; second++) events?.recorded(second);
    await wait(0);
    expect(heard).not.toHaveBeenCalled();

    events?.recorded(271);
    await wait(0);
    expect(heard).toHaveBeenCalledTimes(1);
    expect(live.textContent).toBe("Microphone on, ends in less than 30 seconds");
    expect(line().dataset["voiceKind"]).toBe("warning");
    expect(line().textContent).toContain("4:31");
    observer.disconnect();
  });

  it("VOICE-7, UIPKG-9: the line is directly above the field, the button a picture beside Send", () => {
    expect(line().nextElementSibling).toBe(role("chat"));
    expect(voice().nextElementSibling).toBe(send());
    expect(voice().querySelector("svg")).not.toBeNull();
    expect(voice().textContent).toBe("");
  });

  it("VOICE-3: goes on in the field, so that a key does not start another recording", async () => {
    voice().focus();
    await press(voice());
    await press(voice());
    expect(document.activeElement).toBe(field());

    // Who went elsewhere meanwhile stays there.
    await press(voice());
    role("chat-sort").focus();
    await press(voice());
    expect(document.activeElement).toBe(role("chat-sort"));
  });
});

describe("the wait for the first sound", () => {
  let hear: (heard: boolean) => void;
  beforeEach(() => {
    firstSound = new Promise((resolve) => (hear = resolve));
  });

  it("VOICE-14: asks to wait, and says that the owner can speak only once the microphone was heard", async () => {
    await press(voice());
    expect(voice().dataset["voiceState"]).toBe("waiting");
    expect(voice().getAttribute("aria-disabled")).toBe("false");
    expect(line().dataset["voiceKind"]).toBe("waiting");
    expect(said()).toBe("Microphone on. Wait for the signal\u2026");
    expect(line().textContent).not.toContain("0:00");
    expect(send().disabled).toBe(true);
    expect(events).toBeUndefined();

    hear(true);
    await wait();
    expect(voice().dataset["voiceState"]).toBe("recording");
    expect(line().textContent).toBe("Microphone on0:00Cancel");
  });

  it("VOICE-14: says that nothing comes from the microphone until something does", async () => {
    await press(voice());
    hear(false);
    await wait();
    expect(said()).toBe("Microphone on, but silent. Is it muted?");
    expect(line().dataset["voiceKind"]).toBe("warning");

    events?.heard();
    expect(said()).toBe("Microphone on");
    expect(line().dataset["voiceKind"]).toBe("recording");
  });

  it("VOICE-14, VOICE-4: the button and Cancel turn the microphone off meanwhile", async () => {
    for (const button of [voice, cancel]) {
      await press(voice());
      expect(button().title || button().textContent).toMatch(/Turn the microphone off|Cancel/);
      await press(button());
      expect(on).toBe(false);
      expect(voice().dataset["voiceState"]).toBe("off");
      expect(said()).toBe("");
    }
    expect(requests).toEqual(["POST /speech", "POST /speech"]);
  });
});

describe("the graph of how loud the microphone hears", () => {
  const graph = () => line().querySelector('[data-role="voice-level"]') as SVGElement;
  const highest = () =>
    Math.max(
      ...[...graph().querySelectorAll("rect")].map((bar) => Number(bar.getAttribute("height"))),
    );

  it("VOICE-15: is in the line before Cancel while the microphone is on, and nothing of it stays", async () => {
    expect(graph().hasAttribute("hidden")).toBe(true);
    await press(voice());
    expect(graph().hasAttribute("hidden")).toBe(false);
    expect(graph().nextElementSibling).toBe(cancel());
    expect(highest()).toBe(1);
    hearLevel(0.9);
    expect(highest()).toBe(18);

    await press(voice());
    expect(graph().hasAttribute("hidden")).toBe(true);
    expect(highest()).toBe(1);
  });
});

describe("the pause of the buttons of a dictation", () => {
  it("UI-39, VOICE-4: a second click does not end the recording, nor does an early one cancel it", async () => {
    voice().click();
    await wait(50);
    expect(voice().dataset["voiceState"]).toBe("recording");
    voice().click();
    cancel().click();
    await wait(50);
    expect(voice().dataset["voiceState"]).toBe("recording");

    await wait();
    await press(voice());
    expect(field().value).not.toBe("");
  });

  it("UI-39: a press that comes when the recording has just ended by itself starts no other", async () => {
    await press(voice());
    events?.recorded(300);
    await wait(20);
    expect(voice().dataset["voiceState"]).toBe("off");
    voice().click();
    await wait(20);

    expect(opened).toBe(1);
  });
});

describe("a dictation without a text", () => {
  it("S-VOICE-2, VOICE-4: Cancel leaves the field as it was", async () => {
    type("typed");
    await press(voice());
    await press(cancel());
    expect(on).toBe(false);
    expect(said()).toBe("");

    recognized = new Promise(() => {});
    await press(voice());
    await press(voice());
    await press(cancel());

    expect(requests.at(-1)).toBe("DELETE /speech/<id>");
    expect(field().value).toBe("typed");
    expect(said()).toBe("");
    expect(send().disabled).toBe(false);
  });

  it("S-VOICE-3, VOICE-9: says that the recording was deleted, also in the chat that is shown now", async () => {
    type("typed");
    await press(voice());
    connection.change({ state: "lost", canSend: false });
    expect(said()).toBe("The recording was deleted.");
    expect(field().value).toBe("typed");

    connection.change({ state: "connected", canSend: true });
    await wait();
    await press(voice());
    connection.change({ visit: 1 });
    expect(on).toBe(false);
    expect(said()).toBe("The recording was deleted.");
    expect(field().value).toBe("");

    connection.change({ visit: 2 });
    expect(said()).toBe("");
  });

  it("S-VOICE-5, VOICE-9: on the pairing screen there is no line", async () => {
    await press(voice());
    connection.change({ state: "revoked", canSend: false });

    expect(on).toBe(false);
    expect(line().hidden).toBe(true);
  });

  it("SPEECH-7: closing the page cancels what was sent", async () => {
    recognized = new Promise(() => {});
    await press(voice());
    await press(voice());
    window.dispatchEvent(new Event("pagehide"));

    expect(requests.at(-1)).toBe("DELETE /speech/<id>");
  });

  it("S-VOICE-4: without the recognizer the browser is not asked, and the line names the command", async () => {
    asked = Promise.resolve(answer(503));
    type("typed");
    await press(voice());

    expect(opened).toBe(0);
    expect(said()).toContain("crawdad speech install");
    expect(line().dataset["voiceKind"]).toBe("error");

    // Installed meanwhile.
    asked = Promise.resolve(answer(204));
    await press(voice());
    expect(on).toBe(true);
  });

  it("S-VOICE-4, VOICE-13: every failure has words of its own and leaves the typed text", async () => {
    type("typed");
    const words: string[] = [];
    const fail = async (): Promise<void> => {
      await press(voice());
      if (on) await press(voice());
      words.push(said());
      expect(field().value).toBe("typed");
      expect(line().dataset["voiceKind"]).toBe("error");
    };

    for (const failure of ["missing", "refused", "unusable", "no_access"] as const) {
      refusal = failure;
      await fail();
    }
    expect(words[2]).toBe(
      "The microphone is there but cannot be used. Another program may be using it.",
    );
    refusal = undefined;
    asked = Promise.resolve(answer(503));
    await fail();
    asked = Promise.resolve(answer(429));
    await fail();
    asked = Promise.resolve(answer(204));
    recognized = Promise.resolve(answer(500));
    await fail();
    recognized = Promise.resolve(answer(200, { text: "" }));
    await fail();
    recognized = Promise.reject(new TypeError("no network"));
    // Nobody waits for it yet.
    recognized.catch(() => undefined);
    await fail();

    expect(words).not.toContain("");
    expect(new Set(words).size).toBe(9);

    type("typed more");
    expect(said()).toBe("");
  });
});

describe("texts and marks in the field", () => {
  it("VOICE-12, UI-34: a text that comes back stands above the dictated one, which stays marked", async () => {
    await press(voice());
    await press(voice());
    connection.change({ returned: { id: 1, text: "sent before" } });

    expect(field().value).toBe("sent before\nThen rebase the branch onto main.");
    expect(marked()).toEqual(["Then rebase the branch onto main."]);
  });

  it("UI-18: another chat takes the text with its marks away", async () => {
    await press(voice());
    await press(voice());
    connection.change({ visit: 1 });

    expect(field().value).toBe("");
    expect(marked()).toEqual([]);
    expect(said()).toBe("");
  });

  it("UI-65: the text stays when the chat it was typed in is deleted", () => {
    field().value = "half a tho";
    connection.change({ visit: 1, afterDeleted: true });
    expect(field().value).toBe("half a tho");
    connection.change({ visit: 2, afterDeleted: undefined });
    expect(field().value).toBe("");
  });

  it("VOICE-6: the row of the chat carries the microphone during the recording only", async () => {
    const chat: SessionSummary = {
      session_id: "a",
      title: "Chat a",
      created_at: "2026-12-19T01:00:00Z",
      last_turn_at: "2026-12-19T01:30:00Z",
      state: "idle",
      mode_id: "ask",
      pinned: false,
      archived: false,
      can_fork: false,
    };
    connection.chats.update(chat);
    connection.chats.show("a");
    await press(voice());
    expect(root.querySelectorAll('[data-role="chat-listening"]')).toHaveLength(1);
    await press(voice());
    expect(root.querySelectorAll('[data-role="chat-listening"]')).toHaveLength(0);
  });
});
