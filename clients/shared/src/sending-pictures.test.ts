import { describe, expect, it } from "vitest";
import { ServiceConnection, type SocketEvents } from "./connection";
import type { MessagePicture, ProtocolMessage, SessionSummary, TimelineEntry } from "./index";

const AT = "2026-12-28T10:00:00Z";
const picture = (name: string): MessagePicture => ({
  blob: new Blob([name], { type: "image/png" }),
  width: 40,
  height: 30,
  reduced: false,
});
const A = picture("a");
const B = picture("b");
const summary = (state: SessionSummary["state"], mode = "ask"): SessionSummary => ({
  session_id: "s1",
  title: "t",
  created_at: AT,
  last_turn_at: AT,
  state,
  mode_id: mode,
  pinned: false,
  archived: false,
  can_fork: false,
});
const chatIs = (state: SessionSummary["state"], mode?: string): ProtocolMessage => ({
  type: "session.changed",
  summary: summary(state, mode),
});
const page = (entries: TimelineEntry[], before: string | null = null): ProtocolMessage => ({
  type: "session.history.page",
  session_id: "s1",
  entries,
  before,
});
const mode = (id: string) => ({ id, label: id, description: id, properties: [], available: true });
const settle = () => new Promise((resolve) => setTimeout(resolve, 0));

/** A connection with a socket, requests and pauses that the test plays by hand. */
class Service {
  readonly sent: ProtocolMessage[] = [];
  readonly puts: Array<{ id: string; init: RequestInit; answer: (status?: number) => void }> = [];
  private events: SocketEvents | undefined;
  private pause: (() => void) | undefined;

  readonly connection = new ServiceConnection(
    { protocol: "http:", host: "127.0.0.1:8460" },
    {
      socket: (_url, events) => {
        this.events = events;
        return { send: (data) => this.sent.push(JSON.parse(data)), close: () => {} };
      },
      fetch: (url, init) => {
        if (url === "/device") return Promise.resolve({ status: 200 });
        return new Promise((resolve, reject) => {
          this.puts.push({
            id: url.replace("/pictures/", ""),
            init,
            answer: (status) =>
              status === undefined ? reject(new TypeError("Failed")) : resolve({ status }),
          });
        });
      },
      timers: {
        setTimeout: (callback) => (this.pause = callback),
        clearTimeout: () => {},
      },
    },
  );

  receive(...messages: ProtocolMessage[]): void {
    for (const message of messages) this.events?.message(JSON.stringify(message));
  }
  async open(): Promise<void> {
    await settle();
    this.events?.open();
    this.receive({
      type: "service.ready",
      protocol_version: 1,
      markdown_version: "1.0",
      can_stop: false,
      folder_trusted: true,
      modes: [mode("ask"), mode("sandbox")],
      new_chat_mode: "ask",
      mode_reset_id: "r1",
    } as unknown as ProtocolMessage);
  }
  async lose(): Promise<void> {
    this.events?.close(1006);
    this.pause?.();
    await this.open();
  }
  /** What the client asks again after a loss: the chat is open and this is its last page. */
  shows(entries: TimelineEntry[], before: string | null = null): void {
    this.receive(
      { type: "session.opened", session_id: "s1", summary: summary("idle") },
      page(entries, before),
    );
  }
  async answer(...statuses: Array<number | undefined>): Promise<void> {
    for (const status of statuses) {
      this.puts.at(-1)?.answer(status);
      await settle();
    }
  }
  get messages() {
    return this.sent.filter((message) => message.type === "user.message");
  }
  get entries() {
    return this.connection.conversation.entries;
  }
  get problems(): string[] {
    return this.entries.flatMap((entry) => ("problem" in entry ? [entry.problem] : []));
  }
}

async function empty(): Promise<Service> {
  const service = new Service();
  service.connection.start();
  await service.open();
  return service;
}

/** The chat s1, with one answer that is over. */
async function chat(): Promise<Service> {
  const service = await empty();
  service.connection.send("hello");
  service.receive(
    {
      type: "session.opened",
      session_id: "s1",
      draft_id: "draft-1",
      summary: summary("answering"),
    },
    chatIs("answering"),
    { type: "agent.message.start", session_id: "s1", message_id: "m1" },
    { type: "agent.message.end", session_id: "s1", message_id: "m1" },
    chatIs("idle"),
  );
  service.sent.length = 0;
  return service;
}

const failed = (code: string): ProtocolMessage =>
  ({ type: "error", session_id: "s1", code, message: "no" }) as ProtocolMessage;

describe("sending pictures", () => {
  it("PIC-6, PIC-9: sends them one after another, then the message with their ids", async () => {
    const service = await chat();
    const done = service.connection.sendWithPictures("look", [A, B]);

    expect(service.connection.conversation).toMatchObject({
      canSend: false,
      sendingPictures: true,
    });
    expect(service.puts).toHaveLength(1);
    expect(service.puts[0]?.id).toMatch(/^[0-9a-f]{32}$/);
    expect(service.puts[0]?.init).toMatchObject({
      method: "PUT",
      credentials: "include",
      body: A.blob,
    });
    await service.answer(204);
    expect(service.puts).toHaveLength(2);
    expect(service.messages).toEqual([]);
    await service.answer(204);

    expect(await done).toBe(true);
    const ids = service.puts.map(({ id }) => id);
    expect(new Set(ids).size).toBe(2);
    expect(service.messages).toEqual([
      { type: "user.message", session_id: "s1", text: "look", mode_id: "ask", pictures: ids },
    ]);
    expect(service.connection.conversation).not.toHaveProperty("sendingPictures");
    const size = { width: 40, height: 30 };
    expect(service.entries.at(-1)).toEqual({ kind: "user", text: "look", pictures: [size, size] });

    // The chat has them once the service has taken the message.
    service.receive(chatIs("answering"));
    expect(service.entries.at(-1)).toMatchObject({
      pictures: ids.map((id) => ({ ...size, address: `/pictures/s1/${id}` })),
    });
  });

  it("PIC-6: the first message of a chat may be a picture alone", async () => {
    const service = await empty();
    void service.connection.sendWithPictures("", [A]);
    await service.answer(204);
    expect(service.messages).toMatchObject([
      { draft_id: "draft-1", text: "", pictures: [service.puts[0]?.id] },
    ]);
    service.receive(
      { type: "session.opened", session_id: "s1", draft_id: "draft-1", summary: summary("idle") },
      chatIs("answering"),
    );
    expect(service.entries).toMatchObject([
      { pictures: [{ address: `/pictures/s1/${service.puts[0]?.id}` }] },
    ]);
  });

  it.each([
    [400, "invalid"],
    [401, "not_paired"],
    [403, "forbidden"],
    [409, "failed"],
    [411, "invalid"],
    [413, "too_large"],
    [429, "busy"],
    [500, "failed"],
    [507, "full"],
    [undefined, "offline"],
  ])("PIC-8, PIC-11: the answer %s to the second picture sends no message", async (status, why) => {
    const service = await chat();
    const done = service.connection.sendWithPictures("look", [A, B, A]);
    await service.answer(204, status);

    expect(await done).toBe(false);
    expect(service.puts).toHaveLength(2);
    expect(service.messages).toEqual([]);
    expect(service.problems).toEqual([`picture_${why}`]);
    expect(service.connection.conversation.canSend).toBe(true);

    void service.connection.sendWithPictures("look", [A, B, A]);
    expect(new Set(service.puts.map(({ id }) => id)).size).toBe(3);
  });

  it.each(["new", "deleted"])(
    "PIC-6: a chat that is left (%s) gets neither the rest nor the message",
    async (how) => {
      const service = await chat();
      const done = service.connection.sendWithPictures("look", [A, B]);
      if (how === "new") service.connection.newChat();
      else service.receive({ type: "session.deleted", session_id: "s1", agent_record_left: false });
      expect(service.puts[0]?.init.signal?.aborted).toBe(true);
      await service.answer(204);

      expect(await done).toBe(false);
      expect(service.puts).toHaveLength(1);
      expect(service.messages).toEqual([]);
      expect(service.problems).toEqual([]);
      expect(service.connection.conversation.canSend).toBe(true);
    },
  );

  it("PIC-6: New chat in an empty chat stops the sending too", async () => {
    const service = await empty();
    const done = service.connection.sendWithPictures("look", [A]);
    service.connection.newChat();
    await service.answer(204);
    expect(await done).toBe(false);
    expect(service.messages).toEqual([]);
  });

  it("PIC-8: the message is not sent when another device was first", async () => {
    const service = await chat();
    const done = service.connection.sendWithPictures("look", [A]);
    service.receive(chatIs("answering"));
    await service.answer(204);
    expect(await done).toBe(false);
    expect(service.messages).toEqual([]);
    expect(service.problems).toEqual(["pictures_too_late"]);
  });
});

describe("a message with pictures that comes back", () => {
  async function sent(service: Service): Promise<Service> {
    void service.connection.sendWithPictures("look", [A, B]);
    await service.answer(204, 204);
    return service;
  }
  const back = { text: "look", pictures: [A, B] };
  const owner = (ids: string[]): TimelineEntry =>
    ({
      entry: "user",
      text: "look",
      at: AT,
      pictures: ids.map((id) => ({ id, type: "image/png", width: 40, height: 30 })),
    }) as unknown as TimelineEntry;

  it.each(["picture_gone", "text_not_kept", "chat_mode_changed", "too_many_answers"])(
    "PIC-8: after the error %s",
    async (code) => {
      const service = await sent(await chat());
      service.receive(failed(code));
      expect(service.connection.conversation).toMatchObject({ canSend: true, returned: back });
      expect(service.entries.at(-1)).toMatchObject({ kind: "error", error: { code } });
      expect(service.entries.filter(({ kind }) => kind === "user")).toHaveLength(1);
    },
  );

  it("PIC-8: after session.busy", async () => {
    const service = await sent(await chat());
    service.receive({ type: "session.busy", session_id: "s1" });
    expect(service.connection.conversation.returned).toMatchObject(back);
    expect(service.entries.at(-1)).toEqual({ kind: "notice", notice: "elsewhere" });
  });

  it("PIC-8: not when the agent failed, which has got it", async () => {
    const service = await sent(await chat());
    service.receive(failed("agent_failed"));
    expect(service.connection.conversation).not.toHaveProperty("returned");
    expect(service.entries.at(-2)).toMatchObject({ kind: "user", text: "look" });
  });

  it("PIC-8: an error that was taken for the answer to a change of the mode", async () => {
    const service = await sent(await chat());
    expect(service.connection.setMode("sandbox")).toBe(true);
    service.receive(failed("text_not_kept"));
    expect(service.connection.conversation).not.toHaveProperty("returned");
    service.receive(chatIs("idle", "sandbox"));
    expect(service.connection.conversation.returned).toMatchObject(back);
  });

  it("PIC-8, UI-5: after a loss, when the timeline does not have it", async () => {
    const service = await sent(await chat());
    await service.lose();
    expect(service.connection.conversation).not.toHaveProperty("returned");
    service.shows([{ entry: "user", text: "look", at: AT }]);
    expect(service.connection.conversation).toMatchObject({ canSend: true, returned: back });
    expect(service.problems).toEqual(["message_lost"]);
  });

  it("PIC-8, UI-5: not after a loss, when the timeline has it, on an earlier page too", async () => {
    const service = await sent(await chat());
    const ids = service.puts.map(({ id }) => id);
    await service.lose();
    const answer: TimelineEntry = {
      entry: "agent",
      message_id: "m2",
      text: "long",
      end: "end",
      at: AT,
    };
    service.shows([answer], "c1");
    expect(service.connection.conversation.canSend).toBe(false);
    expect(service.sent.at(-1)).toEqual({
      type: "session.history",
      session_id: "s1",
      before: "c1",
    });
    service.receive(page([owner(ids)]));
    expect(service.connection.conversation).not.toHaveProperty("returned");
    expect(service.problems).toEqual([]);
    expect(service.connection.conversation.canSend).toBe(true);
  });

  it("PIC-8: at once, when the connection goes before a new chat is named", async () => {
    const service = await sent(await empty());
    await service.lose();
    expect(service.connection.conversation).toMatchObject({ canSend: true, returned: back });
    expect(service.problems).toEqual(["first_text_lost"]);
  });

  it.each(["empty", "s1"])(
    "PIC-8: a loss while the pictures are being sent is told (%s)",
    async (which) => {
      const service = await (which === "empty" ? empty() : chat());
      const done = service.connection.sendWithPictures("look", [A, B]);
      await service.lose();
      if (which === "s1") service.shows([]);
      await service.answer(204);
      expect(await done).toBe(false);
      expect(service.puts).toHaveLength(1);
      expect(service.messages.filter((message) => "pictures" in message)).toEqual([]);
      expect(service.problems).toEqual(["pictures_interrupted"]);
      expect(service.connection.conversation).toMatchObject({ canSend: true });
    },
  );

  it("PIC-8, UI-65: when the chat turns out to be deleted after a loss", async () => {
    const service = await sent(await chat());
    await service.lose();
    service.receive(failed("unknown_chat"));
    expect(service.connection.conversation).toMatchObject({ afterDeleted: true, returned: back });
  });
});
