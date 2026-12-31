import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  type Conversation,
  type SessionSummary,
  type SpeechResponse,
} from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "../layout/builtin";
import type { Layout } from "../layout/format";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "../widgets/widget";
import { Dictation, type DictationState } from "./dictation";
import { MicrophoneError, type Microphone, type MicrophoneEvents } from "./microphone";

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
  private readonly listeners = new Set<(conversation: Conversation) => void>();

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }
  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of [...this.listeners]) listener(this.conversation);
  }
  start(): void {}
  readonly send = () => true;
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

/** A microphone the test speaks into; `log` tells the order of what happens to it and to the page. */
class FakeMicrophone {
  on = true;
  events: MicrophoneEvents | undefined;
  sound: Promise<ArrayBuffer> = Promise.resolve(new ArrayBuffer(4));
  firstSound: Promise<boolean> = Promise.resolve(true);

  constructor(private readonly log: string[]) {}

  level: (level: number) => void = () => undefined;
  wait(level: (level: number) => void): Promise<boolean> {
    this.level = level;
    this.log.push("wait");
    return this.firstSound;
  }
  record(events: MicrophoneEvents): void {
    this.log.push("record");
    this.events = events;
  }
  finish(): Promise<ArrayBuffer> {
    this.discard();
    return this.sound;
  }
  discard(): void {
    if (this.on) this.log.push("off");
    this.on = false;
  }
}

/** A promise the test settles. */
function later<T>(): { promise: Promise<T>; give: (value: T) => void } {
  let give: (value: T) => void = () => {};
  const promise = new Promise<T>((resolve) => {
    give = resolve;
  });
  return { promise, give };
}

const answer = (status: number, body: unknown = null): SpeechResponse => ({
  status,
  json: () => Promise.resolve(body),
});

let connection: FakeConnection;
let log: string[];
let microphone: FakeMicrophone;
let requests: string[];
/** What `POST` and `PUT` answer. */
let asked: Promise<SpeechResponse>;
let recognized: Promise<SpeechResponse>;
let open: ReturnType<typeof vi.fn<(signal: AbortSignal) => Promise<Microphone | undefined>>>;
let dictation: Dictation;

beforeEach(() => {
  connection = new FakeConnection();
  log = [];
  microphone = new FakeMicrophone(log);
  requests = [];
  asked = Promise.resolve(answer(204));
  recognized = Promise.resolve(answer(200, { text: "Run the tests." }));
  open = vi.fn(() => Promise.resolve(microphone as unknown as Microphone));
  dictation = new Dictation(connection, {
    open,
    fetch: (url, { method }) => {
      requests.push(`${method} ${url.replace(/[0-9a-f]{32}$/, "<id>")}`);
      return method === "POST"
        ? asked
        : method === "PUT"
          ? recognized
          : Promise.resolve(answer(204));
    },
  });
});

const settle = () => new Promise((resolve) => setTimeout(resolve));

async function record(): Promise<void> {
  await dictation.start();
  expect(dictation.state.phase).toBe("recording");
}

describe("a dictation", () => {
  it("VOICE-2, VOICE-3: asks the service, records, turns the microphone off and gives the text", async () => {
    const phases: string[] = [];
    dictation.subscribe(({ phase }) => phases.push(phase));

    await record();
    expect(requests).toEqual(["POST /speech"]);
    await dictation.finish();

    expect(phases).toEqual(["starting", "waiting", "recording", "recognizing", "off"]);
    expect(requests).toEqual(["POST /speech", "PUT /speech/<id>"]);
    expect(dictation.state).toEqual({
      phase: "off",
      end: { kind: "text", text: "Run the tests." },
    });
  });

  it("VOICE-2: does not ask for the microphone when the service cannot recognize", async () => {
    asked = Promise.resolve(answer(503));

    await dictation.start();

    expect(open).not.toHaveBeenCalled();
    expect(dictation.state).toEqual({
      phase: "off",
      end: { kind: "failure", failure: "not_installed" },
    });
  });

  it("VOICE-2: a second press while it starts does not start another one", async () => {
    await Promise.all([dictation.start(), dictation.start()]);

    expect(open).toHaveBeenCalledTimes(1);
  });

  it("VOICE-7: the page knows of it before the first sound is kept, and until the microphone is off", async () => {
    dictation.subscribe(({ phase }) => log.push(phase));

    await record();
    await dictation.finish();

    expect(log).toEqual([
      "starting",
      "waiting",
      "wait",
      "recording",
      "record",
      "off",
      "recognizing",
      "off",
    ]);
  });

  it("VOICE-8: tells every whole second, warns at 4:30 and ends at 5:00 with the text", async () => {
    await record();
    const seen: DictationState[] = [];
    dictation.subscribe((state) => seen.push(state));

    for (const seconds of [0.5, 1.1, 1.9, 269.9, 270]) microphone.events?.recorded(seconds);
    expect(seen).toEqual([
      { phase: "recording", seconds: 1, ending: false, silent: false },
      { phase: "recording", seconds: 269, ending: false, silent: false },
      { phase: "recording", seconds: 270, ending: true, silent: false },
    ]);
    expect(microphone.on).toBe(true);

    microphone.events?.recorded(300);
    expect(microphone.on).toBe(false);
    await settle();
    expect(dictation.state).toMatchObject({ end: { kind: "text" } });
  });

  it("VOICE-8: an unplugged microphone ends the recording, and its sound is recognized", async () => {
    await record();
    microphone.events?.unplugged();
    await settle();

    expect(dictation.state).toMatchObject({ end: { kind: "text" } });
  });

  it("VOICE-4: cancelling a recording turns the microphone off and sends nothing", async () => {
    await record();
    dictation.cancel();

    expect(microphone.on).toBe(false);
    expect(dictation.state).toEqual({ phase: "off" });
    expect(requests).toEqual(["POST /speech"]);
  });

  it("VOICE-4: cancelling while it is recognized tells the service and drops a late answer", async () => {
    const late = later<SpeechResponse>();
    recognized = late.promise;
    await record();
    const finished = dictation.finish();
    await settle();
    dictation.cancel();
    expect(requests).toEqual(["POST /speech", "PUT /speech/<id>", "DELETE /speech/<id>"]);

    // The next one is not touched by the answer to the one before.
    await record();
    late.give(answer(200, { text: "Too late" }));
    await finished;

    expect(dictation.state.phase).toBe("recording");
  });

  it("VOICE-4: cancelling before the sound is ready sends no sound", async () => {
    const sound = later<ArrayBuffer>();
    microphone.sound = sound.promise;
    await record();
    const finished = dictation.finish();
    dictation.cancel();
    sound.give(new ArrayBuffer(4));
    await finished;

    expect(requests).toEqual(["POST /speech"]);
    expect(dictation.state).toEqual({ phase: "off" });
  });

  it("VOICE-4: cancelling while the service or the browser is asked keeps the microphone off", async () => {
    const service = later<SpeechResponse>();
    asked = service.promise;
    const first = dictation.start();
    dictation.cancel();
    service.give(answer(204));
    await first;
    expect(open).not.toHaveBeenCalled();

    asked = Promise.resolve(answer(204));
    const browser = later<Microphone | undefined>();
    open.mockReturnValue(browser.promise);
    const second = dictation.start();
    await settle();
    dictation.cancel();
    expect(open.mock.calls[0]?.[0].aborted).toBe(true);
    browser.give(microphone as unknown as Microphone);
    await second;

    expect(microphone.on).toBe(false);
    expect(dictation.state).toEqual({ phase: "off" });
  });

  it.each([
    ["the connection is lost", { state: "lost" }],
    ["the device is revoked", { state: "revoked" }],
    ["another chat is shown", { visit: 1 }],
  ] as const)("VOICE-9: cancels when %s, and says that it was deleted", async (_, update) => {
    await record();
    connection.change(update);
    expect(microphone.on).toBe(false);
    expect(dictation.state).toEqual({ phase: "off", end: { kind: "deleted" } });

    connection.change({ state: "connected" });
    recognized = later<SpeechResponse>().promise;
    await record();
    void dictation.finish();
    await settle();
    connection.change({ state: "lost", visit: 2 });
    expect(requests.at(-1)).toBe("DELETE /speech/<id>");
    expect(dictation.state).toEqual({ phase: "off", end: { kind: "deleted" } });
  });

  it("VOICE-9: a dictation that has not begun to record ends without a word about a recording", async () => {
    asked = later<SpeechResponse>().promise;
    void dictation.start();
    connection.change({ visit: 1 });

    expect(dictation.state).toEqual({ phase: "off" });
  });

  it("VOICE-14: a microphone that is silent at first is recorded, and the first sound is told once", async () => {
    microphone.firstSound = Promise.resolve(false);
    await record();
    expect(dictation.state).toMatchObject({ silent: true });
    microphone.events?.recorded(1);
    expect(dictation.state).toMatchObject({ seconds: 1, silent: true });

    microphone.events?.heard();
    expect(dictation.state).toMatchObject({ seconds: 1, silent: false });
    await dictation.finish();
    microphone.events?.heard();
    expect(dictation.state.phase).toBe("off");
  });

  it("VOICE-15: tells how loud it is while the microphone is on, and not after", async () => {
    const levels: number[] = [];
    dictation.onLevel((level) => levels.push(level));
    dictation.subscribe(({ phase }) => {
      if (phase === "waiting") setTimeout(() => microphone.level(0.1));
    });
    const heard = later<boolean>();
    microphone.firstSound = heard.promise;
    const started = dictation.start();
    await settle();
    await settle();
    heard.give(true);
    await started;
    microphone.level(0.2);
    await dictation.finish();
    microphone.level(0.3);

    expect(levels).toEqual([0.1, 0.2]);
  });

  it.each([
    ["the owner cancels", () => dictation.cancel(), { phase: "off" }],
    [
      "the connection is lost",
      () => connection.change({ state: "lost" }),
      { phase: "off", end: { kind: "deleted" } },
    ],
    [
      "another chat is shown",
      () => connection.change({ visit: 1 }),
      { phase: "off", end: { kind: "deleted" } },
    ],
  ])(
    "VOICE-14, VOICE-9: turns off a microphone that is waited for when %s",
    async (_, leave, end) => {
      const heard = later<boolean>();
      microphone.firstSound = heard.promise;
      const started = dictation.start();
      await settle();
      expect(dictation.state).toEqual({ phase: "waiting" });

      leave();
      expect(microphone.on).toBe(false);
      heard.give(true);
      await started;

      expect(microphone.events).toBeUndefined();
      expect(dictation.state).toEqual(end);
      expect(requests).toEqual(["POST /speech"]);
    },
  );

  it("VOICE-14, VOICE-13: a microphone that gives nothing is turned off", async () => {
    microphone.firstSound = Promise.reject(new MicrophoneError("unusable"));
    await dictation.start();

    expect(microphone.on).toBe(false);
    expect(dictation.state).toMatchObject({ end: { failure: "unusable" } });
  });

  it("VOICE-9: goes on in another window and while the field is disabled", async () => {
    await record();
    window.dispatchEvent(new Event("blur"));
    document.dispatchEvent(new Event("visibilitychange"));
    connection.change({ canSend: false, canStop: true });

    expect(microphone.on).toBe(true);
    expect(dictation.state.phase).toBe("recording");
  });

  it("SPEECH-8, VOICE-9: a recording the service dropped was deleted", async () => {
    recognized = Promise.resolve(answer(409));
    await record();
    await dictation.finish();

    expect(dictation.state).toEqual({ phase: "off", end: { kind: "deleted" } });
  });

  it("VOICE-13: tells no speech from a failure, and why the microphone is not on", async () => {
    const failure = () => (dictation.state.phase === "off" ? dictation.state.end : undefined);
    recognized = Promise.resolve(answer(200, { text: "" }));
    await record();
    await dictation.finish();
    expect(failure()).toEqual({ kind: "failure", failure: "silence" });

    // Pressed twice at once: there is no sound to send.
    microphone.sound = Promise.resolve(new ArrayBuffer(0));
    requests = [];
    await record();
    await dictation.finish();
    expect(failure()).toEqual({ kind: "failure", failure: "silence" });
    expect(requests).toEqual(["POST /speech"]);

    microphone.sound = Promise.reject(new Error("no memory"));
    await record();
    await dictation.finish();
    expect(failure()).toEqual({ kind: "failure", failure: "failed" });

    recognized = Promise.resolve(answer(500));
    microphone.sound = Promise.resolve(new ArrayBuffer(4));
    await record();
    await dictation.finish();
    expect(failure()).toEqual({ kind: "failure", failure: "failed" });

    open.mockRejectedValueOnce(new MicrophoneError("refused"));
    await dictation.start();
    expect(failure()).toEqual({ kind: "failure", failure: "refused" });
  });

  it("VOICE-13: a microphone that cannot record is turned off", async () => {
    microphone.record = () => {
      throw new Error("no worklet");
    };
    await dictation.start();

    expect(microphone.on).toBe(false);
    expect(dictation.state).toMatchObject({ end: { failure: "unusable" } });
  });
});

describe("the signs that the microphone is on", () => {
  let root: HTMLElement;
  const chat = (id: string): SessionSummary => ({
    session_id: id,
    title: `Chat ${id}`,
    created_at: "2026-12-19T01:00:00Z",
    last_turn_at: "2026-12-19T01:30:00Z",
    state: "answering",
    mode_id: "ask",
    pinned: false,
    archived: false,
    can_fork: false,
  });
  const listening = () =>
    [...root.querySelectorAll('[data-role="chat-listening"]')].map(
      (sign) => sign.closest("button")?.querySelector('[data-role="chat-title"]')?.textContent,
    );

  beforeEach(() => {
    root = document.createElement("div");
    document.body.replaceChildren(root);
  });

  it("VOICE-5, VOICE-6: the title begins with a microphone, and the row of the chat has one", async () => {
    mountPage(root, BUILTIN_LAYOUT, { connection, dictation, reload: () => {} });
    connection.chats.update(chat("a"));
    connection.chats.update(chat("b"));
    connection.chats.show("a");
    expect(document.title).toBe("Crawdad (desktop)");
    expect(listening()).toEqual([]);

    let atFirstSound: unknown;
    microphone.wait = () => {
      atFirstSound = [document.title, listening()];
      return Promise.resolve(true);
    };
    await record();

    expect(atFirstSound).toEqual(["🎤 Microphone on – Crawdad (desktop)", ["Chat a"]]);
    const sign = root.querySelector('[data-role="chat-listening"]');
    expect(sign?.getAttribute("role")).toBe("img");
    expect(sign?.getAttribute("aria-label")).toBe("Microphone on");

    await dictation.finish();
    expect(document.title).toBe("Crawdad (desktop)");
    expect(listening()).toEqual([]);
  });

  it("VOICE-6: an empty chat has no row to mark, and its title still says it", async () => {
    mountPage(root, BUILTIN_LAYOUT, { connection, dictation, reload: () => {} });
    connection.chats.update(chat("a"));
    connection.chats.show(undefined);
    await record();

    expect(listening()).toEqual([]);
    expect(document.title).toMatch(/^🎤 Microphone on/);
  });

  it("VOICE-9: a field that only moves keeps the recording, one that goes away cancels it", async () => {
    const lists = new Map<string, EventTarget & { matches: boolean }>();
    const matchMedia = (query: string): MediaQueryList => {
      const list = lists.get(query) ?? Object.assign(new EventTarget(), { matches: false });
      lists.set(query, list);
      return list as unknown as MediaQueryList;
    };
    const set = (query: string, matches: boolean): void => {
      const list = lists.get(query);
      if (!list) throw new Error(`Nobody asked for ${query}`);
      list.matches = matches;
      list.dispatchEvent(new Event("change"));
    };
    const layout: Layout = {
      format: 1,
      variants: [
        {
          media: "(width: 1px)",
          root: { region: "app", slots: [{ slot: "main", widgets: ["title"] }] },
        },
        {
          media: "(width: 2px)",
          root: { region: "app", slots: [{ slot: "side", widgets: ["title", "composer"] }] },
        },
        { root: { region: "app", slots: [{ slot: "main", widgets: ["composer"] }] } },
      ],
    };
    mountPage(root, layout, { connection, dictation, matchMedia, reload: () => {} });
    await record();

    set("(width: 2px)", true);
    expect(root.querySelector('[data-slot="side"] cd-composer')).not.toBeNull();
    expect(microphone.on).toBe(true);

    set("(width: 1px)", true);
    expect(microphone.on).toBe(false);
    expect(dictation.state).toEqual({ phase: "off", end: { kind: "deleted" } });
  });
});
