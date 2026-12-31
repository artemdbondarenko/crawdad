import { afterEach, describe, expect, it, vi } from "vitest";
import {
  ServiceConnection,
  answerParts,
  browserSocket,
  serviceUrl,
  toolKind,
  type Conversation,
  type DeviceResponse,
  type SocketEvents,
  type Timers,
} from "./connection";
import type {
  AgentApprovalRequest,
  ChangedFileEntry,
  Mode,
  ProtocolMessage,
  SessionSummary,
  TimelineEntry,
  TrustItem,
} from "./index";
import type { ChangesChanged } from "./generated/protocol";

/** A socket the test drives by hand: it records what the client sends and plays the service. */
class FakeSocket {
  /** What the client sent, but the requests for the list of chats, which go with every connection. */
  readonly sent: ProtocolMessage[] = [];
  readonly lists: ProtocolMessage[] = [];
  closed = false;
  url = "";
  opened = 0;
  private events: SocketEvents | undefined;

  readonly factory = (url: string, events: SocketEvents) => {
    this.url = url;
    this.events = events;
    this.opened++;
    this.closed = false;
    return {
      send: (data: string) => {
        const message = JSON.parse(data) as ProtocolMessage;
        (message.type === "session.list" ? this.lists : this.sent).push(message);
      },
      close: () => {
        this.closed = true;
      },
    };
  };

  open(): void {
    this.events?.open();
  }

  receive(message: ProtocolMessage): void {
    this.events?.message(JSON.stringify(message));
  }

  receiveRaw(data: string): void {
    this.events?.message(data);
  }

  drop(code = 1006): void {
    this.events?.close(code);
  }
}

/** Plays `GET /device`: each call takes the next answer, a status or a network failure. */
class FakeDevice {
  readonly calls: Array<{ url: string; init: RequestInit }> = [];
  readonly answers: Array<number | "offline"> = [];

  readonly fetch = (url: string, init: RequestInit): Promise<DeviceResponse> => {
    this.calls.push({ url, init });
    const answer = this.answers.shift() ?? 200;
    return answer === "offline"
      ? Promise.reject(new TypeError("Failed to fetch"))
      : Promise.resolve({ status: answer });
  };
}

/** Timers the test fires by hand; it sees every delay the connection asked for. */
class FakeTimers implements Timers {
  readonly delays: number[] = [];
  private pending: Array<{ id: number; callback: () => void }> = [];
  private nextId = 1;

  setTimeout(callback: () => void, ms: number): unknown {
    const id = this.nextId++;
    this.delays.push(ms);
    this.pending.push({ id, callback });
    return id;
  }

  clearTimeout(handle: unknown): void {
    this.pending = this.pending.filter((timer) => timer.id !== handle);
  }

  get waiting(): number {
    return this.pending.length;
  }

  /** Fires the earliest timer and lets the device check it started finish. */
  async fire(): Promise<void> {
    const timer = this.pending.shift();
    if (!timer) throw new Error("no timer is waiting");
    timer.callback();
    await settle();
  }
}

/** Lets pending promises, such as the answer of `GET /device`, run. */
function settle(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

interface Parts {
  socket: FakeSocket;
  device: FakeDevice;
  timers: FakeTimers;
  connection: ServiceConnection;
  seen: Conversation[];
}

function create(protocol = "http:"): Parts {
  const socket = new FakeSocket();
  const device = new FakeDevice();
  const timers = new FakeTimers();
  const connection = new ServiceConnection(
    { protocol, host: "127.0.0.1:8460" },
    { socket: socket.factory, fetch: device.fetch, timers },
  );
  const seen: Conversation[] = [];
  connection.subscribe((conversation) => seen.push(conversation));
  return { socket, device, timers, connection, seen };
}

/** A started connection whose device check passed, so its socket is open. */
async function connect(): Promise<Parts> {
  const parts = create();
  parts.connection.start();
  await settle();
  return parts;
}

function start(id: string): ProtocolMessage {
  return { type: "agent.message.start", session_id: "s1", message_id: id };
}

function delta(id: string, text: string): ProtocolMessage {
  return { type: "agent.message.delta", session_id: "s1", message_id: id, text };
}

function end(id: string): ProtocolMessage {
  return { type: "agent.message.end", session_id: "s1", message_id: id };
}

const ASK: Mode = {
  id: "ask",
  label: "Ask",
  description: "Asks.",
  unasked: ["read_command"],
  decides: "owner",
  bounded_by: "os_sandbox",
  safe: true,
  hides_paths: true,
  available: true,
};

function ready(canStop = false, trusted = true): ProtocolMessage {
  return {
    type: "service.ready",
    can_stop: canStop,
    markdown_version: "1.0",
    modes: [ASK],
    new_chat_mode: "ask",
    mode_reset_id: "r1",
    folder_trusted: trusted,
  };
}

type State = SessionSummary["state"];

const AT = "2026-12-19T10:00:00Z";

function summary(state: State, mode = "ask"): SessionSummary {
  return {
    session_id: "s1",
    title: "first",
    created_at: "2026-12-19T10:00:00Z",
    last_turn_at: "2026-12-19T10:00:00Z",
    state,
    mode_id: mode,
    pinned: false,
    archived: false,
    can_fork: false,
  };
}

function chatIs(state: State, mode?: string): ProtocolMessage {
  return { type: "session.changed", summary: summary(state, mode) };
}

function historyPage(entries: TimelineEntry[], before: string | null = null): ProtocolMessage {
  return { type: "session.history.page", session_id: "s1", entries, before };
}

/** Says that the service is ready with `message`, and gets the chat `s1` with nothing in it. */
function getChat(
  { socket, connection, seen }: Parts,
  message: ProtocolMessage,
  mode?: string,
): void {
  socket.open();
  socket.receive(message);
  connection.send("first");
  const sent = socket.sent.at(-1);
  const draft = sent && "draft_id" in sent ? sent.draft_id : undefined;
  socket.receive({
    type: "session.opened",
    session_id: "s1",
    ...(draft === undefined ? {} : { draft_id: draft }),
    summary: summary("answering", mode),
  });
  socket.receive(start("m0"));
  socket.receive(end("m0"));
  socket.receive(chatIs("idle", mode));
  socket.receive(historyPage([]));
  socket.sent.length = 0;
  seen.length = 0;
}

/** A connection that shows the chat `s1`. */
async function connected(): Promise<Parts> {
  const parts = await connect();
  getChat(parts, ready());
  return parts;
}

describe("serviceUrl", () => {
  it("points at /ws of the host that served the page", () => {
    expect(serviceUrl({ protocol: "http:", host: "127.0.0.1:8460" })).toBe(
      "ws://127.0.0.1:8460/ws",
    );
  });

  it("uses wss when the page came over https", () => {
    expect(serviceUrl({ protocol: "https:", host: "box.tail1.ts.net:8460" })).toBe(
      "wss://box.tail1.ts.net:8460/ws",
    );
  });
});

describe("ServiceConnection", () => {
  it("UI-1: opens the socket at the service address", async () => {
    const { socket } = await connect();

    expect(socket.url).toBe("ws://127.0.0.1:8460/ws");
  });

  it("UI-1, MSG-3: is connecting until the service is ready, then connected with an empty chat", async () => {
    const { socket, connection } = await connect();
    expect(connection.conversation.state).toBe("connecting");

    // An open socket is not enough: the service says when it is ready.
    socket.open();
    expect(connection.conversation.state).toBe("connecting");

    socket.receive(ready());
    expect(connection.conversation.state).toBe("connected");
    expect(connection.conversation.canSend).toBe(true);
    expect(socket.sent).toEqual([]);
  });

  it("UI-23, SES-2: the first text of an empty chat goes with a draft id and gets the chat its id", async () => {
    const { socket, connection } = await connect();
    socket.receive(ready());

    expect(connection.send("hello")).toBe(true);
    expect(socket.sent).toEqual([
      { type: "user.message", draft_id: "draft-1", text: "hello", mode_id: "ask" },
    ]);
    expect(connection.conversation.canSend).toBe(false);

    const opened = { type: "session.opened", session_id: "s1", summary: summary("answering") };
    // An answer to a draft this client did not send changes nothing.
    socket.receive({ ...opened, draft_id: "draft-9", session_id: "s9" } as ProtocolMessage);
    socket.receive({ ...opened, draft_id: "draft-1" } as ProtocolMessage);
    socket.receive(chatIs("answering"));
    socket.receive(start("m1"));
    socket.receive(end("m1"));
    socket.receive(chatIs("idle"));
    connection.send("again");

    expect(socket.sent.at(-1)).toEqual({
      type: "user.message",
      session_id: "s1",
      text: "again",
      mode_id: "ask",
    });
    // It is the same chat all along, though it got its id on the way.
    expect(connection.conversation.visit).toBe(0);
    // Nothing had to be read from the timeline.
    expect(socket.sent).toHaveLength(2);
  });

  it("UI-23: a first text that is refused leaves the chat empty, and the next one starts it", async () => {
    const { socket, connection } = await connect();
    socket.receive(ready());
    connection.send("hello");

    socket.receive({
      type: "error",
      draft_id: "draft-1",
      code: "new_chat_mode_changed",
      message: "Not now",
    });

    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "error",
      error: { code: "new_chat_mode_changed", message: "Not now" },
    });
    expect(connection.conversation.canSend).toBe(true);
    connection.send("again");
    expect(socket.sent.at(-1)).toEqual({
      type: "user.message",
      draft_id: "draft-2",
      text: "again",
      mode_id: "ask",
    });
  });

  it("UI-23: a connection lost before the first text was answered says so", async () => {
    const { socket, timers, connection } = await connect();
    socket.receive(ready());
    connection.send("hello");

    socket.drop();
    await timers.fire();
    socket.receive(ready());

    expect(connection.conversation.entries).toEqual([
      { kind: "user", text: "hello" },
      { kind: "error", problem: "first_text_lost" },
    ]);
    expect(connection.conversation.canSend).toBe(true);
    expect(socket.sent).toHaveLength(1);
  });

  it("UI-26: a busy chat gives the text back and says why", async () => {
    const { socket, connection } = await connected();
    connection.send("hi");

    socket.receive({ type: "session.busy", session_id: "s1" });

    expect(connection.conversation.entries).toEqual([{ kind: "notice", notice: "elsewhere" }]);
    expect(connection.conversation.returned).toEqual({ id: 1, text: "hi" });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-5: is lost when the socket closes, and cannot send any more", async () => {
    const { socket, connection } = await connected();

    socket.drop();

    expect(connection.conversation.state).toBe("lost");
    expect(connection.conversation.canSend).toBe(false);
    expect(connection.send("hi")).toBe(false);
    expect(socket.sent).toEqual([]);
  });

  it("MD-19: the conversation has the version of the Markdown of answers that service.ready says", async () => {
    const { socket, connection } = await connect();
    socket.open();
    expect(connection.conversation.markdownVersion).toBeUndefined();

    socket.receive(ready());
    expect(connection.conversation.markdownVersion).toBe("1.0");

    // A new connection tells it again, and its word holds.
    socket.receive({ ...ready(), markdown_version: "1.1" } as ProtocolMessage);
    expect(connection.conversation.markdownVersion).toBe("1.1");
  });

  it("MSG-3: sends nothing before service.ready", async () => {
    const { socket, connection } = await connect();
    socket.open();

    expect(connection.send("too early")).toBe(false);

    expect(socket.sent).toEqual([]);
    expect(connection.conversation.entries).toEqual([]);
  });

  it("MSG-3, UI-2: sends the text as user.message of its chat and shows it", async () => {
    const { socket, connection } = await connected();

    expect(connection.send("hi")).toBe(true);

    expect(socket.sent).toEqual([
      { type: "user.message", session_id: "s1", text: "hi", mode_id: "ask" },
    ]);
    expect(connection.conversation.entries).toEqual([{ kind: "user", text: "hi" }]);
  });

  it("MSG-5, UI-3, UI-4: joins the parts of an answer into one message, finished by end", async () => {
    const { socket, connection } = await connected();
    connection.send("hi");
    // Waiting for the answer: no second text until it is complete.
    expect(connection.conversation.canSend).toBe(false);
    expect(connection.send("again")).toBe(false);

    socket.receive(start("m1"));
    socket.receive(delta("m1", "You"));
    socket.receive(delta("m1", " said:"));
    socket.receive(delta("m1", " hi"));
    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "agent",
      id: "m1",
      text: "You said: hi",
      items: [],
      complete: false,
    });

    socket.receive(end("m1"));

    expect(connection.conversation.entries).toEqual([
      { kind: "user", text: "hi" },
      { kind: "agent", id: "m1", text: "You said: hi", items: [], complete: true },
    ]);
    expect(connection.conversation.canSend).toBe(true);
  });

  it("MSG-4, MSG-5: keeps the parts of two answers apart", async () => {
    const { socket, connection } = await connected();

    socket.receive(start("m1"));
    socket.receive(start("m2"));
    socket.receive(delta("m1", "one"));
    socket.receive(delta("m2", "two"));
    // A part whose start was not seen still lands in its own message.
    socket.receive(delta("m3", "three"));

    expect(connection.conversation.entries).toEqual([
      { kind: "agent", id: "m1", text: "one", items: [], complete: false },
      { kind: "agent", id: "m2", text: "two", items: [], complete: false },
      { kind: "agent", id: "m3", text: "three", items: [], complete: false },
    ]);
  });

  it("UI-7: shows an error in the conversation and lets the user send again", async () => {
    const { socket, connection } = await connected();
    connection.send("hi");

    socket.receive({
      type: "error",
      session_id: "s1",
      code: "agent_failed",
      message: "The agent could not answer",
    });

    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "error",
      error: { code: "agent_failed", message: "The agent could not answer" },
    });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("shows a message it cannot read as an error", async () => {
    const { socket, connection } = await connected();

    socket.receiveRaw("{not json");

    expect(connection.conversation.entries).toEqual([
      { kind: "error", problem: "unreadable_message" },
    ]);
  });

  it("ignores user.message from the service: only clients send it", async () => {
    const { socket, connection, seen } = await connected();
    const before = seen.length;

    socket.receive({ type: "user.message", session_id: "s1", text: "echo", mode_id: "ask" });

    expect(connection.conversation.entries).toEqual([]);
    expect(seen).toHaveLength(before);
  });

  it("gives every subscriber a snapshot that later parts do not change", async () => {
    const { socket, connection, seen } = await connected();
    socket.receive(start("m1"));
    socket.receive({ type: "agent.message.delta", session_id: "s1", message_id: "m1", text: "a" });
    const snapshot = connection.conversation;

    socket.receive({ type: "agent.message.delta", session_id: "s1", message_id: "m1", text: "b" });

    expect(snapshot.entries).toEqual([
      { kind: "agent", id: "m1", text: "a", items: [], complete: false },
    ]);
    expect(seen.at(-1)?.entries).toEqual([
      { kind: "agent", id: "m1", text: "ab", items: [], complete: false },
    ]);
  });

  it("tells the subscriber about every change, and stops after unsubscribe", async () => {
    const { socket, connection, seen } = await connect();
    const late: Conversation[] = [];
    const unsubscribe = connection.subscribe((conversation) => late.push(conversation));

    socket.receive(ready());
    unsubscribe();
    connection.send("hi");

    expect(seen.map((conversation) => conversation.state)).toEqual(["connected", "connected"]);
    expect(seen.at(-1)?.entries).toEqual([{ kind: "user", text: "hi" }]);
    expect(late).toHaveLength(1);
  });

  it("closes the socket when closed by the client", async () => {
    const { socket, connection } = await connected();

    connection.close();

    expect(socket.closed).toBe(true);
  });
});

describe("ServiceConnection with device keys", () => {
  it("UI-1, SCREEN-1: does nothing until started, then asks GET /device with the cookie before opening the socket", async () => {
    const { socket, device, connection } = create();
    expect(device.calls).toEqual([]);

    connection.start();
    // The socket waits for the answer of the device check.
    expect(device.calls).toHaveLength(1);
    expect(socket.opened).toBe(0);
    await settle();

    expect(device.calls[0]?.url).toBe("/device");
    expect(device.calls[0]?.init).toMatchObject({ method: "GET", credentials: "include" });
    expect(socket.opened).toBe(1);
  });

  it("starts only once while running", async () => {
    const { socket, device, connection } = create();

    connection.start();
    connection.start();
    await settle();

    expect(device.calls).toHaveLength(1);
    expect(socket.opened).toBe(1);
  });

  it("opens a wss socket when the page came over https", async () => {
    const { socket, connection } = create("https:");

    connection.start();
    await settle();

    expect(socket.url).toBe("wss://127.0.0.1:8460/ws");
  });

  it("UI-1: says the address is wrong and stops when the service refuses the page with 403", async () => {
    const { socket, device, timers, connection } = create();
    device.answers.push(403);

    connection.start();
    await settle();

    // Opened at another name of the machine, such as localhost: no retry can fix that.
    expect(connection.conversation.state).toBe("wrong_address");
    expect(connection.conversation.canSend).toBe(false);
    expect(socket.opened).toBe(0);
    expect(timers.waiting).toBe(0);
  });

  it("UI-1: stops on 403 from the device check after a lost connection too", async () => {
    const { socket, device, timers, connection } = create();
    device.answers.push(200, 403);

    connection.start();
    await settle();
    socket.drop(1006);
    await timers.fire();

    expect(connection.conversation.state).toBe("wrong_address");
    expect(socket.opened).toBe(1);
    expect(timers.waiting).toBe(0);
  });

  it("SCREEN-1: is unpaired and stops when the service does not know the device", async () => {
    const { socket, device, timers, connection } = create();
    device.answers.push(401);

    connection.start();
    await settle();

    // The page shows the pairing screen; nothing is retried behind it.
    expect(connection.conversation.state).toBe("unpaired");
    expect(connection.conversation.canSend).toBe(false);
    expect(socket.opened).toBe(0);
    expect(timers.waiting).toBe(0);
  });

  it("SCREEN-4: can be started again after pairing", async () => {
    const { socket, device, connection } = create();
    device.answers.push(401, 200);
    connection.start();
    await settle();

    connection.start();
    expect(connection.conversation.state).toBe("connecting");
    await settle();

    expect(socket.opened).toBe(1);
  });

  it("UI-8, MSG-11: is revoked on close code 4001 and never reconnects", async () => {
    const { socket, device, timers, connection } = await connected();
    connection.send("hi");

    socket.drop(4001);

    expect(connection.conversation.state).toBe("revoked");
    expect(connection.conversation.canSend).toBe(false);
    // The conversation so far stays on the screen.
    expect(connection.conversation.entries).toEqual([{ kind: "user", text: "hi" }]);
    expect(timers.waiting).toBe(0);
    expect(device.calls).toHaveLength(1);
    expect(socket.opened).toBe(1);
  });

  it("UI-5, WS-6: after any other close checks the device again and shows the chat from its timeline", async () => {
    const { socket, device, timers, connection } = await connected();
    connection.send("hi");

    socket.drop(1006);
    expect(connection.conversation.state).toBe("lost");
    expect(timers.delays).toEqual([1000]);

    // The pause is over: GET /device answers 200 and a new socket opens.
    await timers.fire();
    expect(device.calls).toHaveLength(2);
    expect(socket.opened).toBe(2);
    expect(connection.conversation.state).toBe("lost");

    socket.open();
    socket.sent.length = 0;
    socket.receive(ready());
    expect(socket.sent).toEqual([
      { type: "session.open", session_id: "s1" },
      { type: "session.history", session_id: "s1" },
    ]);
    // What was shown stays, and input waits, until the timeline is here (UI-9).
    expect(connection.conversation.state).toBe("connected");
    expect(connection.conversation.canSend).toBe(false);
    expect(connection.conversation.entries).toEqual([{ kind: "user", text: "hi" }]);

    socket.receive({ type: "session.opened", session_id: "s1", summary: summary("interrupted") });
    expect(connection.conversation.canSend).toBe(false);
    socket.receive(
      historyPage([
        { entry: "user", text: "hi", at: AT },
        {
          entry: "tool",
          message_id: "m1",
          tool_id: "t1",
          kind: "read",
          title: "a",
          status: "done",
        },
        { entry: "agent", message_id: "m1", text: "You", end: "interrupted", at: AT },
        { entry: "note", note: "interrupted", at: AT },
      ]),
    );
    expect(connection.conversation.entries).toEqual([
      { kind: "user", text: "hi" },
      {
        kind: "agent",
        id: "m1",
        text: "You",
        items: [{ kind: "tool", toolId: "t1", toolKind: "read", title: "a", status: "done" }],
        complete: false,
        interrupted: true,
      },
      { kind: "notice", notice: "interrupted" },
    ]);
    expect(connection.conversation.canSend).toBe(true);
    connection.send("again");
    expect(socket.sent.at(-1)).toEqual({
      type: "user.message",
      session_id: "s1",
      text: "again",
      mode_id: "ask",
    });
  });

  it("UI-5, UI-65: a chat the service does not have any more is left, and the next text starts another", async () => {
    const { socket, timers, connection } = await connected();
    connection.send("hi");
    socket.drop();
    await timers.fire();
    socket.receive(ready());

    // One answer to session.open, one to session.history.
    socket.receive({
      type: "error",
      session_id: "s1",
      code: "unknown_chat",
      message: "Unknown session: s1",
    });
    socket.receive({
      type: "error",
      session_id: "s1",
      code: "unknown_chat",
      message: "Unknown session: s1",
    });

    expect(connection.conversation.entries).toEqual([{ kind: "notice", notice: "deleted" }]);
    expect(connection.conversation.afterDeleted).toBe(true);
    expect(connection.chats.find("s1")).toBeUndefined();
    connection.send("again");
    expect(socket.sent.at(-1)).toMatchObject({ type: "user.message", draft_id: "draft-2" });
  });

  it("UI-5: a timeline that cannot be read leaves the chat as it was shown", async () => {
    const { socket, timers, connection } = await connected();
    socket.drop();
    await timers.fire();
    socket.receive(ready());
    socket.receive({ type: "session.opened", session_id: "s1", summary: summary("idle") });

    socket.receive({
      type: "error",
      session_id: "s1",
      code: "timeline_unreadable",
      message: "The timeline could not be read",
    });

    expect(connection.conversation.canSend).toBe(true);
    connection.send("again");
    expect(socket.sent.at(-1)).toMatchObject({ type: "user.message", session_id: "s1" });
  });

  it("UI-9: marks an answer cut off by a lost connection as interrupted, and it grows no more", async () => {
    const { socket, timers, connection } = await connected();
    connection.send("hello world");
    socket.receive({ type: "agent.message.start", session_id: "s1", message_id: "m1" });
    socket.receive({
      type: "agent.message.delta",
      session_id: "s1",
      message_id: "m1",
      text: "You",
    });

    socket.drop(1006);

    expect(connection.conversation.entries).toEqual([
      { kind: "user", text: "hello world" },
      { kind: "agent", id: "m1", text: "You", items: [], complete: false, interrupted: true },
    ]);
    // A late part of the closed socket changes nothing.
    socket.receive({
      type: "agent.message.delta",
      session_id: "s1",
      message_id: "m1",
      text: " said",
    });
    expect(connection.conversation.entries.at(-1)).toMatchObject({
      text: "You",
      interrupted: true,
    });

    // It stays so on the next connection, until the timeline is here.
    await timers.fire();
    socket.open();
    socket.receive(ready());
    expect(connection.conversation.entries.at(-1)).toMatchObject({ id: "m1", interrupted: true });
  });

  it("UI-9: leaves complete answers unmarked when the connection ends", async () => {
    const { socket, connection } = await connected();
    connection.send("hi");
    socket.receive({ type: "agent.message.start", session_id: "s1", message_id: "m1" });
    socket.receive({
      type: "agent.message.delta",
      session_id: "s1",
      message_id: "m1",
      text: "You said: hi",
    });
    socket.receive({ type: "agent.message.end", session_id: "s1", message_id: "m1" });

    socket.drop(4001);

    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "agent",
      id: "m1",
      text: "You said: hi",
      items: [],
      complete: true,
    });
  });

  it("UI-5: becomes unpaired when the device check after a close answers 401", async () => {
    const { socket, device, timers, connection } = await connected();
    device.answers.push(401);

    // A key revoked while the socket was down: the handshake fails as a plain close.
    socket.drop(1006);
    await timers.fire();

    expect(connection.conversation.state).toBe("unpaired");
    expect(socket.opened).toBe(1);
    expect(timers.waiting).toBe(0);
  });

  it("UI-1, UI-5: retries an unreachable service with pauses doubling up to 30 seconds", async () => {
    const { socket, device, timers, connection } = create();
    device.answers.push("offline", 503, 502, 500, "offline", "offline", "offline", "offline");

    connection.start();
    await settle();
    for (let i = 0; i < 7; i++) await timers.fire();

    expect(timers.delays).toEqual([1000, 2000, 4000, 8000, 16000, 30000, 30000, 30000]);
    expect(connection.conversation.state).toBe("connecting");
    expect(socket.opened).toBe(0);

    // The service is back: the next check passes and the socket opens.
    await timers.fire();
    expect(socket.opened).toBe(1);
  });

  it("UI-5: counts a socket that closes before service.ready as a failure, and service.ready resets the pause", async () => {
    const { socket, timers } = await connect();

    // The handshake is refused twice: the pauses grow.
    socket.drop(1006);
    await timers.fire();
    socket.drop(1006);
    await timers.fire();
    expect(timers.delays).toEqual([1000, 2000]);

    // The service is ready, then drops: the pause starts from one second again.
    socket.open();
    socket.receive(ready());
    socket.drop(1006);
    expect(timers.delays).toEqual([1000, 2000, 1000]);
  });

  it("close() stops a pending retry and a device check in flight", async () => {
    const lost = await connected();
    lost.socket.drop(1006);
    lost.connection.close();
    expect(lost.timers.waiting).toBe(0);

    const checking = create();
    checking.connection.start();
    checking.connection.close();
    await settle();
    expect(checking.socket.opened).toBe(0);
    expect(checking.timers.waiting).toBe(0);
  });

  it("ignores events of a socket it has closed", async () => {
    const { socket, timers, connection, seen } = await connected();
    connection.close();
    const before = seen.length;

    socket.receive(ready());
    socket.drop(1006);

    expect(seen).toHaveLength(before);
    expect(timers.waiting).toBe(0);
  });
});

describe("browserSocket", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("wires a browser WebSocket to the events and passes sends and close through", () => {
    const created: Array<{
      url: string;
      onopen: (() => void) | null;
      onmessage: ((event: { data: unknown }) => void) | null;
      onclose: ((event: { code: number }) => void) | null;
      send: ReturnType<typeof vi.fn>;
      close: ReturnType<typeof vi.fn>;
    }> = [];
    vi.stubGlobal(
      "WebSocket",
      class {
        onopen = null;
        onmessage = null;
        onclose = null;
        send = vi.fn();
        close = vi.fn();
        constructor(public url: string) {
          created.push(this);
        }
      },
    );
    const events = { open: vi.fn(), message: vi.fn(), close: vi.fn() };

    const socket = browserSocket("ws://h/ws", events);
    const ws = created[0];
    if (!ws) throw new Error("no WebSocket was created");
    ws.onopen?.();
    ws.onmessage?.({ data: "text" });
    // A binary frame is not part of the protocol; it is not passed on.
    ws.onmessage?.({ data: new ArrayBuffer(1) });
    ws.onclose?.({ code: 4001 });
    socket.send("out");
    socket.close();

    expect(ws.url).toBe("ws://h/ws");
    expect(events.open).toHaveBeenCalledOnce();
    expect(events.message).toHaveBeenCalledExactlyOnceWith("text");
    expect(events.close).toHaveBeenCalledExactlyOnceWith(4001);
    expect(ws.send).toHaveBeenCalledWith("out");
    expect(ws.close).toHaveBeenCalledOnce();
  });
});

function tool(
  status: "running" | "done" | "failed" | "declined",
  kind = "execute",
  title = "echo hello",
): ProtocolMessage {
  return {
    type: "agent.tool",
    session_id: "s1",
    message_id: "m2",
    tool_id: "t1",
    kind,
    title,
    status,
  };
}

/** The request of `S-MSG-5`. */
function request(id = "r1"): ProtocolMessage {
  return {
    type: "agent.approval.request",
    session_id: "s1",
    message_id: "m2",
    request_id: id,
    tool_id: "t1",
    kind: "execute",
    title: "Run echo hello",
    details: "The fake agent asks to run: echo hello",
    options: [
      { id: "allow", label: "Allow", kind: "allow_once" },
      { id: "decline", label: "Decline", kind: "reject_once" },
    ],
  };
}

/** A connection whose agent can stop an answer, as in `S-MSG-7`. */
async function stoppable(): Promise<Parts> {
  const parts = await connect();
  getChat(parts, ready(true));
  return parts;
}

/** The answer `m2` of the conversation. */
function answerOf(conversation: Conversation) {
  const entry = conversation.entries.find((item) => item.kind === "agent" && item.id === "m2");
  if (entry?.kind !== "agent") throw new Error("no answer m2");
  return entry;
}

const OPEN_REQUEST = {
  kind: "request",
  requestId: "r1",
  toolId: "t1",
  toolKind: "execute",
  title: "Run echo hello",
  details: "The fake agent asks to run: echo hello",
  options: [
    { id: "allow", label: "Allow", kind: "allow_once" },
    { id: "decline", label: "Decline", kind: "reject_once" },
  ],
  state: "open",
};

describe("ServiceConnection with tool calls, requests and Stop", () => {
  it("UI-3: interleaves text and actions without splitting text on a status update", async () => {
    const { socket, connection } = await connected();
    socket.receive(start("m2"));
    socket.receive(delta("m2", "same"));
    socket.receive(tool("running"));
    socket.receive(delta("m2", "sa"));
    socket.receive(tool("done"));
    socket.receive(delta("m2", "me"));
    socket.receive(request());
    socket.receive(delta("m2", "  "));
    const parts = () => answerParts(answerOf(connection.conversation));
    expect(parts()).toMatchObject([
      { kind: "text", text: "same", intermediate: true },
      { kind: "tool", status: "done" },
      { kind: "text", text: "same", intermediate: true },
      { kind: "request" },
    ]);
    socket.receive(end("m2"));
    expect(parts()[2]).toMatchObject({ intermediate: false });
  });

  it("S-MSG-5, UI-12–UI-14: shows the tool call and the request inside the answer, and sends the owner's choice once", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(tool("running"));
    socket.receive(request());

    expect(answerOf(connection.conversation).items).toEqual([
      { kind: "tool", toolId: "t1", toolKind: "execute", title: "echo hello", status: "running" },
      OPEN_REQUEST,
    ]);
    // UI-2, UI-12: input stays disabled, the buttons work.
    expect(connection.conversation.canSend).toBe(false);

    expect(connection.answer("r1", "allow")).toBe(true);
    // UI-13: a request is answered once.
    expect(connection.answer("r1", "decline")).toBe(false);
    expect(socket.sent.slice(1)).toEqual([
      { type: "approval.answer", session_id: "s1", request_id: "r1", option_id: "allow" },
    ]);
    expect(answerOf(connection.conversation).items[1]).toEqual({
      ...OPEN_REQUEST,
      state: "chosen",
      chosenOptionId: "allow",
    });

    socket.receive(tool("done"));
    socket.receive(delta("m2", "You said: hello"));
    socket.receive({ type: "agent.message.end", session_id: "s1", message_id: "m2" });

    const answer = answerOf(connection.conversation);
    // UI-14: the tool call is updated in place.
    expect(answer.items).toEqual([
      { kind: "tool", toolId: "t1", toolKind: "execute", title: "echo hello", status: "done" },
      { ...OPEN_REQUEST, state: "chosen", chosenOptionId: "allow" },
    ]);
    expect(answer.text).toBe("You said: hello");
    expect(answer.complete).toBe(true);
    expect(connection.conversation.canSend).toBe(true);
  });

  it("S-MSG-6: sends a declining choice the same way", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: rm -rf build");
    socket.receive(start("m2"));
    socket.receive(request());

    expect(connection.answer("r1", "decline")).toBe(true);
    socket.receive(tool("declined", "execute", "rm -rf build"));

    expect(socket.sent.at(-1)).toEqual({
      type: "approval.answer",
      session_id: "s1",
      request_id: "r1",
      option_id: "decline",
    });
    expect(answerOf(connection.conversation).items[1]).toMatchObject({
      kind: "tool",
      status: "declined",
    });
  });

  it("UI-13: sends nothing for an option the request does not have, or a request it never saw", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());

    expect(connection.answer("r1", "maybe")).toBe(false);
    expect(connection.answer("r9", "allow")).toBe(false);

    expect(socket.sent).toHaveLength(1);
    expect(answerOf(connection.conversation).items[0]).toEqual(OPEN_REQUEST);
  });

  it("MSG-17, UI-13: a request closed by agent.approval.closed can no longer be answered", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());

    socket.receive({
      type: "agent.approval.closed",
      session_id: "s1",
      message_id: "m2",
      request_id: "r1",
    });

    expect(answerOf(connection.conversation).items[0]).toEqual({
      ...OPEN_REQUEST,
      state: "closed",
    });
    expect(connection.answer("r1", "allow")).toBe(false);
    expect(socket.sent).toHaveLength(1);
  });

  it("MSG-17: agent.approval.closed does not change a request the owner has answered", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());
    connection.answer("r1", "allow");

    socket.receive({
      type: "agent.approval.closed",
      session_id: "s1",
      message_id: "m2",
      request_id: "r1",
    });
    // Closing a request it never saw changes nothing either.
    socket.receive({
      type: "agent.approval.closed",
      session_id: "s1",
      message_id: "m2",
      request_id: "r9",
    });

    expect(answerOf(connection.conversation).items).toEqual([
      { ...OPEN_REQUEST, state: "chosen", chosenOptionId: "allow" },
    ]);
  });

  it("MSG-17: the end of an answer closes its open requests", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());

    socket.receive({ type: "agent.message.end", session_id: "s1", message_id: "m2" });

    expect(answerOf(connection.conversation).items[0]).toMatchObject({ state: "closed" });
    expect(connection.answer("r1", "allow")).toBe(false);
  });

  it("shows a repeated request only once", async () => {
    const { socket, connection } = await connected();
    socket.receive(start("m2"));
    socket.receive(request());
    socket.receive(request());

    expect(answerOf(connection.conversation).items).toHaveLength(1);
  });

  it("keeps a request without a tool call without tool_id", async () => {
    const { socket, connection } = await connected();
    const withoutTool: Partial<AgentApprovalRequest> = { ...(request() as AgentApprovalRequest) };
    delete withoutTool.tool_id;
    socket.receive(withoutTool as AgentApprovalRequest);

    expect(answerOf(connection.conversation).items[0]).not.toHaveProperty("toolId");
  });

  it("S-MSG-8, MSG-21: shows a tool call declined without asking, with no request", async () => {
    const { socket, connection } = await connected();
    connection.send("refuse: curl example.com");
    socket.receive(start("m2"));
    socket.receive(tool("declined", "execute", "curl example.com"));
    socket.receive(delta("m2", "Declined: curl example.com"));
    socket.receive({ type: "agent.message.end", session_id: "s1", message_id: "m2" });

    expect(answerOf(connection.conversation)).toEqual({
      kind: "agent",
      id: "m2",
      text: "Declined: curl example.com",
      items: [
        {
          kind: "tool",
          toolId: "t1",
          toolKind: "execute",
          title: "curl example.com",
          status: "declined",
        },
      ],
      complete: true,
    });
  });

  it("UI-14: shows a kind it does not know as other", async () => {
    const { socket, connection } = await connected();
    socket.receive(tool("running", "teleport"));
    socket.receive({ ...(request() as object), kind: "teleport" } as ProtocolMessage);

    expect(
      answerOf(connection.conversation).items.map((item) => "toolKind" in item && item.toolKind),
    ).toEqual(["other", "other"]);
  });

  it("MSG-3, UI-15: offers Stop only while an answer is under way and the agent can stop it", async () => {
    const plain = await connected();
    plain.connection.send("hi");
    expect(plain.connection.conversation.canStop).toBe(false);
    expect(plain.connection.stop()).toBe(false);
    expect(plain.socket.sent).toHaveLength(1);

    const { connection } = await stoppable();
    expect(connection.conversation.canStop).toBe(false);
    expect(connection.stop()).toBe(false);
    connection.send("hi");
    expect(connection.conversation.canStop).toBe(true);
  });

  it("S-MSG-7, UI-15: Stop sends turn.stop; the stopped answer is marked, its request closed, and input accepted again", async () => {
    const { socket, connection } = await stoppable();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(tool("running"));
    socket.receive(request());

    expect(connection.stop()).toBe(true);
    expect(socket.sent.at(-1)).toEqual({ type: "turn.stop", session_id: "s1" });

    socket.receive({
      type: "agent.approval.closed",
      session_id: "s1",
      message_id: "m2",
      request_id: "r1",
    });
    socket.receive(tool("declined"));
    socket.receive({ type: "agent.message.stopped", session_id: "s1", message_id: "m2" });

    const answer = answerOf(connection.conversation);
    expect(answer.stopped).toBe(true);
    expect(answer.complete).toBe(true);
    expect(answer.items).toEqual([
      { kind: "tool", toolId: "t1", toolKind: "execute", title: "echo hello", status: "declined" },
      { ...OPEN_REQUEST, state: "closed" },
    ]);
    expect(connection.conversation.canSend).toBe(true);
    expect(connection.conversation.canStop).toBe(false);

    // S-MSG-7 step 4: the next text goes into the same session.
    expect(connection.send("again")).toBe(true);
    expect(socket.sent.at(-1)).toEqual({
      type: "user.message",
      session_id: "s1",
      text: "again",
      mode_id: "ask",
    });
  });

  it("MSG-9: an error during the answer closes its open requests", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());

    socket.receive({
      type: "error",
      session_id: "s1",
      code: "agent_failed",
      message: "The agent could not answer",
    });

    expect(answerOf(connection.conversation).items[0]).toMatchObject({ state: "closed" });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-9: a lost connection closes the requests of the interrupted answer and forgets can_stop", async () => {
    const { socket, connection, timers } = await stoppable();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());

    socket.drop();

    expect(answerOf(connection.conversation)).toMatchObject({ interrupted: true });
    expect(answerOf(connection.conversation).items[0]).toMatchObject({ state: "closed" });
    expect(connection.answer("r1", "allow")).toBe(false);

    await timers.fire();
    socket.open();
    socket.receive(ready());
    socket.receive({ type: "session.opened", session_id: "s1", summary: summary("idle") });
    socket.receive(historyPage([]));
    expect(connection.send("hi")).toBe(true);
    expect(connection.conversation.canStop).toBe(false);
  });

  it("ignores approval.answer and turn.stop from the service: only clients send them", async () => {
    const { socket, connection, seen } = await connected();
    const before = seen.length;

    socket.receive({ type: "approval.answer", session_id: "s1", request_id: "r1", option_id: "x" });
    socket.receive({ type: "turn.stop", session_id: "s1" });

    expect(connection.conversation.entries).toEqual([]);
    expect(seen).toHaveLength(before);
  });

  it("gives snapshots whose tool calls and requests later events do not change", async () => {
    const { socket, connection } = await connected();
    socket.receive(tool("running"));
    socket.receive(request());
    const snapshot = connection.conversation;

    socket.receive(tool("done"));
    connection.answer("r1", "allow");

    expect(answerOf(snapshot).items).toEqual([
      { kind: "tool", toolId: "t1", toolKind: "execute", title: "echo hello", status: "running" },
      OPEN_REQUEST,
    ]);
  });
});

describe("toolKind", () => {
  it("UI-14: keeps the kinds of MSG-15 and turns any other into other", () => {
    for (const kind of [
      "read",
      "edit",
      "delete",
      "move",
      "search",
      "execute",
      "think",
      "fetch",
      "other",
    ]) {
      expect(toolKind(kind)).toBe(kind);
    }
    expect(toolKind("Execute")).toBe("other");
    expect(toolKind("")).toBe("other");
  });
});

describe("the mode of the chat", () => {
  const ask = ASK;
  const sandbox: Mode = { ...ask, id: "sandbox", label: "Sandbox", safe: false };
  const full: Mode = {
    ...ask,
    id: "full",
    label: "Full",
    available: false,
    unavailable_because: "home_folder",
  };
  const withModes: ProtocolMessage = {
    type: "service.ready",
    can_stop: true,
    markdown_version: "1.0",
    modes: [ask, sandbox, full],
    new_chat_mode: "ask",
    mode_reset_id: "r1",
    folder_trusted: true,
  };
  const changedTo = (mode: string, state: State = "idle"): ProtocolMessage => chatIs(state, mode);
  const error = (message: string): ProtocolMessage => ({
    type: "error",
    session_id: "s1",
    code: "agent_failed",
    message,
  });

  async function connectWithModes(): Promise<Parts> {
    const parts = await connect();
    getChat(parts, withModes, "ask");
    return parts;
  }

  it("UI-27: an empty chat is in the mode of a new chat, and its first text carries it", async () => {
    const { socket, connection } = await connect();
    socket.receive(withModes);
    expect(connection.conversation.mode).toMatchObject({ current: ask, newChat: ask, empty: true });
    // It has no mode of its own to change.
    expect(connection.setMode("sandbox")).toBe(false);

    expect(connection.setNewChatMode("sandbox")).toBe(true);
    socket.receive({ type: "settings.changed", new_chat_mode: "sandbox", mode_reset_id: "r1" });
    expect(connection.conversation.mode).toMatchObject({ current: sandbox, empty: true });
    connection.send("hi");
    expect(socket.sent.at(-1)).toMatchObject({ draft_id: "draft-1", mode_id: "sandbox" });
  });

  it("UI-27: every text carries the mode of the chat", async () => {
    const { socket, connection } = await connectWithModes();
    expect(connection.conversation.mode).toEqual({
      modes: [ask, sandbox, full],
      current: ask,
      newChat: ask,
    });

    connection.send("hi");
    expect(socket.sent.at(-1)).toEqual({
      type: "user.message",
      session_id: "s1",
      text: "hi",
      mode_id: "ask",
    });
  });

  it("UI-28: a change is shown once the service confirms it, and no text goes before that", async () => {
    const { socket, connection } = await connectWithModes();

    expect(connection.setMode("sandbox")).toBe(true);
    expect(socket.sent.at(-1)).toEqual({
      type: "session.mode.set",
      session_id: "s1",
      mode_id: "sandbox",
    });
    expect(connection.conversation.mode?.current).toBe(connection.conversation.mode?.modes[0]);
    expect(connection.conversation.canSend).toBe(false);
    expect(connection.setMode("sandbox")).toBe(false);

    socket.receive(changedTo("sandbox"));
    expect(connection.conversation.mode?.current.id).toBe("sandbox");
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-28: a mode that is not there, not available or already set is not sent", async () => {
    const { socket, connection } = await connectWithModes();
    expect(connection.setMode("full")).toBe(false);
    expect(connection.setMode("nothing")).toBe(false);
    expect(connection.setMode("ask")).toBe(false);
    socket.drop();
    expect(connection.setMode("sandbox")).toBe(false);
    expect(socket.sent).toEqual([]);
  });

  it("UI-30: a change during an answer keeps the mode of the answer until it ends", async () => {
    const { socket, connection } = await connectWithModes();
    connection.send("hi");
    socket.receive(start("m1"));
    connection.setMode("sandbox");
    socket.receive(changedTo("sandbox", "answering"));
    expect(connection.conversation.mode).toMatchObject({
      current: { id: "sandbox" },
      answering: { id: "ask" },
    });

    socket.receive(end("m1"));
    expect(connection.conversation.mode?.answering).toBeUndefined();
  });

  it("UI-7: a refused change leaves the answer under way alone", async () => {
    const { socket, connection } = await connectWithModes();
    connection.send("hi");
    socket.receive(start("m1"));
    connection.setMode("sandbox");
    socket.receive(error("The mode of the chat changes too often"));
    expect(connection.conversation).toMatchObject({ canSend: false, canStop: true });
    expect(connection.conversation.mode?.current.id).toBe("ask");

    socket.receive(end("m1"));
    expect(connection.conversation.canSend).toBe(true);
    expect(connection.setMode("sandbox")).toBe(true);
  });

  it("UI-7: a refused change with no answer under way accepts input again", async () => {
    const { socket, connection } = await connectWithModes();
    connection.setMode("sandbox");
    socket.receive(error("no"));
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-7: an answer that fails while a change is on its way still gives the input back", async () => {
    const { socket, connection } = await connectWithModes();
    connection.send("hi");
    connection.setMode("sandbox");
    socket.receive(error("The agent could not answer"));
    socket.receive(changedTo("sandbox"));
    expect(connection.conversation.canSend).toBe(true);

    connection.send("again");
    connection.setMode("ask");
    socket.receive(error("The agent could not answer"));
    socket.receive(error("The mode of the chat changes too often"));
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-31: the answer itself goes on in the mode of the option the owner chose", async () => {
    const { socket, connection } = await connectWithModes();
    connection.send("plan: go");
    socket.receive(start("m1"));
    socket.receive({
      type: "agent.approval.request",
      session_id: "s1",
      message_id: "m1",
      request_id: "r1",
      kind: "other",
      title: "Go on",
      details: "",
      options: [{ id: "go", label: "Go on", kind: "allow_once", mode_id: "sandbox" }],
    });
    connection.answer("r1", "go");
    socket.receive(changedTo("sandbox", "waiting"));

    expect(connection.conversation.mode?.current.id).toBe("sandbox");
    expect(connection.conversation.mode?.answering).toBeUndefined();
  });

  it("UI-32: the mode of new chats is shown once confirmed and leaves the chat alone", async () => {
    const { socket, connection } = await connectWithModes();
    expect(connection.setNewChatMode("ask")).toBe(false);
    expect(connection.setNewChatMode("full")).toBe(false);
    expect(connection.setNewChatMode("sandbox")).toBe(true);
    expect(socket.sent).toEqual([{ type: "settings.new_chat_mode.set", mode_id: "sandbox" }]);
    expect(connection.conversation.mode?.newChat.id).toBe("ask");
    expect(connection.conversation.canSend).toBe(true);

    socket.receive({ type: "settings.changed", new_chat_mode: "sandbox", mode_reset_id: "r1" });
    expect(connection.conversation.mode).toMatchObject({
      current: { id: "ask" },
      newChat: { id: "sandbox" },
    });

    socket.drop();
    expect(connection.setNewChatMode("ask")).toBe(false);
  });

  it("UI-7: an error that names no chat leaves the answer and a change of the mode alone", async () => {
    const { socket, connection } = await connectWithModes();
    connection.send("hi");
    socket.receive(start("m1"));
    connection.setMode("sandbox");
    socket.receive({
      type: "error",
      code: "new_chat_mode_not_saved",
      message: "The mode of new chats could not be saved",
    });

    expect(connection.conversation.entries.at(-1)).toMatchObject({ kind: "error" });
    expect(connection.conversation).toMatchObject({ canSend: false, canStop: true });
    expect(connection.setMode("sandbox")).toBe(false);
  });

  it("UI-5, UI-27: the chat keeps its mode over a lost connection", async () => {
    const { socket, timers, connection } = await connectWithModes();
    socket.drop();
    await timers.fire();
    socket.receive(withModes);
    socket.receive({
      type: "session.opened",
      session_id: "s1",
      summary: summary("idle", "sandbox"),
    });
    expect(connection.conversation.mode).toMatchObject({ current: sandbox, newChat: ask });
  });

  it("UI-33: a change of the mode is read from the timeline as a notice", async () => {
    const { socket, connection } = await connectWithModes();
    connection.setMode("sandbox");
    socket.receive(changedTo("sandbox"));
    expect(socket.sent.at(-1)).toEqual({ type: "session.history", session_id: "s1" });
    // A text sent before the page is here stays below it.
    connection.send("hi");

    socket.receive(
      historyPage([
        { entry: "mode", mode_id: "sandbox", by: "owner", device: "laptop", at: AT },
        { entry: "mode", mode_id: "sandbox", by: "agent", device: "laptop", at: AT },
        { entry: "mode", mode_id: "ask", by: "reset", at: AT },
        { entry: "mode", mode_id: "gone", by: "reset", at: AT },
      ]),
    );

    expect(connection.conversation.entries).toEqual([
      { kind: "notice", notice: "mode_owner", mode: "Sandbox", device: "laptop" },
      { kind: "notice", notice: "mode_agent", mode: "Sandbox" },
      { kind: "notice", notice: "mode_reset", mode: "Ask" },
      { kind: "notice", notice: "mode_reset", mode: "gone" },
      { kind: "user", text: "hi" },
    ]);
    expect(connection.conversation.canSend).toBe(false);
  });
});

describe("the timeline of the chat", () => {
  const user = (text: string): TimelineEntry => ({ entry: "user", text, at: AT });
  const agent = (
    id: string,
    text: string,
    end: "end" | "stopped" | "failed" | "interrupted" | null,
  ): TimelineEntry => ({ entry: "agent", message_id: id, text, end, at: AT });
  const approval = (id: string, outcome: string | null): TimelineEntry => ({
    entry: "approval",
    message_id: "m2",
    request_id: id,
    tool_id: "t1",
    kind: "execute",
    title: "Run echo hello",
    details: "The fake agent asks to run: echo hello",
    options: [
      { id: "allow", label: "Allow", kind: "allow_once" },
      { id: "decline", label: "Decline", kind: "reject_once" },
    ],
    outcome,
  });

  /** The chat `s1` opened again in `state`, with its timeline still to come. */
  async function reopened(state: State): Promise<Parts> {
    const parts = await stoppable();
    parts.socket.drop();
    await parts.timers.fire();
    parts.socket.receive(ready(true));
    parts.socket.receive({ type: "session.opened", session_id: "s1", summary: summary(state) });
    parts.socket.sent.length = 0;
    return parts;
  }

  it("UI-3, UI-33: keeps a notice between two segments after reopening", async () => {
    const { socket, connection } = await reopened("idle");
    socket.receive(
      historyPage([
        agent("m2", "a", "end"),
        approval("r1", "allow"),
        agent("m2", "b", "end"),
        { entry: "mode", mode_id: "ask", by: "reset", at: AT },
        agent("m2", "c", "end"),
      ]),
    );
    expect(answerParts(answerOf(connection.conversation))).toMatchObject([
      { kind: "text", text: "a", intermediate: true },
      { kind: "request", state: "chosen" },
      { kind: "text", text: "b", intermediate: false },
      { kind: "notice", notice: "mode_reset" },
      { kind: "text", text: "c", intermediate: false },
    ]);
  });

  it("UI-24: shows the notes of the service and how every answer ended", async () => {
    const { socket, connection } = await reopened("idle");
    socket.receive(
      historyPage([
        { entry: "note", note: "context_lost", at: AT },
        agent("m1", "one, ", "end"),
        agent("m1", "two", "end"),
        agent("m3", "x", "stopped"),
        { entry: "note", note: "no_client", at: AT },
        agent("m4", "y", "failed"),
        { entry: "note", note: "device_revoked", at: AT },
      ]),
    );

    expect(connection.conversation.entries).toEqual([
      { kind: "notice", notice: "context_lost" },
      { kind: "agent", id: "m1", text: "one, two", items: [], complete: true },
      { kind: "agent", id: "m3", text: "x", items: [], complete: true, stopped: true },
      { kind: "notice", notice: "no_client" },
      { kind: "agent", id: "m4", text: "y", items: [], complete: false, interrupted: true },
      { kind: "notice", notice: "device_revoked" },
    ]);
  });

  it("SES-17, UI-22: an answer under way goes on from the page, and its request can be answered", async () => {
    const { socket, connection } = await reopened("waiting");
    socket.receive(
      historyPage([
        user("approve: hello"),
        approval("r0", "decline"),
        approval("r2", "declined"),
        approval("r1", null),
        agent("m2", "so ", null),
      ]),
    );

    expect(answerOf(connection.conversation).items).toEqual([
      { ...OPEN_REQUEST, requestId: "r0", state: "chosen", chosenOptionId: "decline" },
      { ...OPEN_REQUEST, requestId: "r2", state: "closed" },
      OPEN_REQUEST,
    ]);
    expect(connection.conversation).toMatchObject({ canSend: false, canStop: true });
    expect(connection.answer("r1", "allow")).toBe(true);
    socket.receive(delta("m2", "far"));
    socket.receive(end("m2"));
    expect(answerOf(connection.conversation)).toMatchObject({ text: "so far", complete: true });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-12: an open request that did not fit the last page is read from the one before", async () => {
    const { socket, connection } = await reopened("waiting");
    socket.receive(historyPage([agent("m2", "long", null)], "1:0"));
    expect(socket.sent).toEqual([{ type: "session.history", session_id: "s1", before: "1:0" }]);
    expect(connection.conversation.canStop).toBe(true);

    socket.receive(historyPage([user("approve: hello"), approval("r1", null)]));

    expect(answerOf(connection.conversation)).toMatchObject({
      text: "long",
      items: [OPEN_REQUEST],
    });
    expect(socket.sent).toHaveLength(1);
  });

  it("UI-22: what another device writes in the chat is shown", async () => {
    const { socket, connection } = await connected();

    socket.receive(chatIs("answering"));
    expect(connection.conversation.canSend).toBe(false);
    expect(socket.sent).toEqual([{ type: "session.history", session_id: "s1" }]);
    socket.receive(start("m2"));
    socket.receive(historyPage([user("from the phone"), agent("m2", "", null)]));
    socket.receive(delta("m2", "answer"));
    expect(connection.conversation.entries).toMatchObject([
      { kind: "user", text: "from the phone" },
      { kind: "agent", text: "answer" },
    ]);

    // It failed: only the other device is told why.
    socket.receive(chatIs("idle"));
    expect(answerOf(connection.conversation)).toMatchObject({ interrupted: true });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("PIC-7, PIC-20: shows the pictures of the owner and that the agent has not seen them", async () => {
    const { socket, connection } = await connected();
    const picture = { id: "p1", type: "image/png" as const, width: 40, height: 30 };
    const shown = [{ address: "/pictures/s1/p1", width: 40, height: 30 }];

    socket.receive(chatIs("answering"));
    socket.receive(
      historyPage([
        { entry: "user", text: "old", at: AT, pictures: [picture], unseen: true },
        { entry: "user", text: "", at: AT, pictures: [picture] },
      ]),
    );
    expect(connection.conversation.entries).toEqual([
      { kind: "user", text: "old", pictures: shown, unseen: true },
      { kind: "user", text: "", pictures: shown },
    ]);

    socket.receive({ type: "user.pictures.unseen", session_id: "s2" });
    expect(connection.conversation.entries[1]).not.toHaveProperty("unseen");
    socket.receive({ type: "user.pictures.unseen", session_id: "s1" });
    expect(connection.conversation.entries[1]).toMatchObject({ text: "", unseen: true });
  });

  describe("pictures of an answer", () => {
    const PICTURE = { id: "p1", type: "image/png" as const, width: 40, height: 30 };
    const SHOWN = { address: "/pictures/s1/p1", width: 40, height: 30 };
    const partsOf = (connection: ServiceConnection) => {
      const answer = connection.conversation.entries.findLast((entry) => entry.kind === "agent");
      return answer?.kind === "agent" ? answerParts(answer) : [];
    };
    const picturesOf = (connection: ServiceConnection) =>
      partsOf(connection).map((part) => (part.kind === "text" ? part.pictures : part.kind));
    const told = (place: number, source: string, more: object = { picture: PICTURE }) =>
      ({
        type: "agent.picture",
        session_id: "s1",
        message_id: "m1",
        place,
        source,
        ...more,
      }) as ProtocolMessage;
    const call = {
      message_id: "m1",
      tool_id: "t",
      kind: "read",
      title: "read",
      status: "done" as const,
    };
    const text = (value: string, pictures?: object[]) =>
      ({
        entry: "agent",
        message_id: "m1",
        text: value,
        end: "end",
        at: AT,
        ...(pictures && { pictures }),
      }) as TimelineEntry;

    it("PIC-27, UI-3: a live place counts through the segments of the answer", async () => {
      const { socket, connection } = await connected();
      socket.receive(chatIs("answering"));
      socket.receive(historyPage([]));
      socket.receive(start("m1"));
      socket.receive(delta("m1", "`![a](a.png)` ![b](b.png)"));
      socket.receive({ type: "agent.tool", session_id: "s1", ...call });
      socket.receive(delta("m1", "![c](c.png)"));
      // It may come once the next segment has begun.
      socket.receive(told(2, "b.png"));
      socket.receive(told(3, "c.png", { problem: "missing" }));

      const [first, tool, second] = picturesOf(connection);
      expect(first).toMatchObject({ 2: { source: "b.png", picture: SHOWN } });
      expect(tool).toBe("tool");
      expect(second).toMatchObject({ 1: { source: "c.png", problem: "missing" } });
    });

    it("PIC-28: a picture without a place stands between the texts and ends a segment", async () => {
      const { socket, connection } = await connected();
      const alone = { type: "agent.picture", session_id: "s1", message_id: "m1" } as const;
      socket.receive(start("m1"));
      socket.receive(delta("m1", "a"));
      socket.receive({ ...alone, picture: PICTURE });
      socket.receive(delta("m1", "b"));
      socket.receive({ ...alone, problem: "no_space" });
      const live = partsOf(connection);
      expect(live).toMatchObject([
        { kind: "text", text: "a", intermediate: false },
        { kind: "picture", picture: SHOWN },
        { kind: "text", text: "b", intermediate: false },
        { kind: "picture", problem: "no_space" },
      ]);

      socket.receive(chatIs("idle"));
      connection.openChat("s2");
      connection.openChat("s1");
      socket.receive({ type: "session.opened", session_id: "s1", summary: summary("idle") });
      socket.receive(
        historyPage([
          { ...text("a"), end: null } as TimelineEntry,
          { entry: "picture", message_id: "m1", picture: PICTURE },
          { ...text("b"), end: null } as TimelineEntry,
          { entry: "picture", message_id: "m1", problem: "no_space" },
        ]),
      );
      expect(partsOf(connection)).toEqual(live);
    });

    it("SES-17, PIC-27: pictures of a page belong to their segment, wherever the page begins", async () => {
      const whole: TimelineEntry[] = [
        text("![a](a.png) one", [{ place: 1, source: "a.png", picture: PICTURE }]),
        { entry: "tool", ...call },
        text("", [{ place: 1, source: "b.png", problem: "too_large" }]),
        text("", [{ place: 2, source: "c.png", shown: true }]),
        text("![b](b.png) "),
        text("![c](c.png)"),
      ];
      for (let cut = 0; cut < whole.length; cut++) {
        const { socket, connection } = await connected();
        connection.openChat("s2");
        connection.openChat("s1");
        socket.receive({ type: "session.opened", session_id: "s1", summary: summary("idle") });
        socket.receive(historyPage(whole.slice(cut), cut === 0 ? null : "c:1"));
        if (cut > 0) socket.receive(historyPage(whole.slice(0, cut)));

        const parts = partsOf(connection);
        expect(
          parts.map((part) => (part.kind === "text" ? part.text : part.kind)),
          `cut at ${cut}`,
        ).toEqual(["![a](a.png) one", "tool", "![b](b.png) ![c](c.png)"]);
        expect(picturesOf(connection), `cut at ${cut}`).toEqual([
          { 1: { source: "a.png", picture: SHOWN } },
          "tool",
          { 1: { source: "b.png", problem: "too_large" }, 2: { source: "c.png", shown: true } },
        ]);
      }
    });

    it("SES-17, PIC-27: a picture keeps its place when a page begins inside its segment", async () => {
      const entries: TimelineEntry[] = [
        text("![a](a.png) one ", [{ place: 1, source: "a.png", problem: "missing" }]),
        text("![b](b.png)", [{ place: 2, source: "b.png", picture: PICTURE }]),
        { entry: "tool", ...call },
        text("![c](c.png)", [{ place: 1, source: "c.png", problem: "too_many" }]),
      ];
      const { socket, connection } = await connected();
      connection.openChat("s2");
      connection.openChat("s1");
      socket.receive({ type: "session.opened", session_id: "s1", summary: summary("idle") });
      socket.receive(historyPage(entries.slice(2), "c:2"));
      socket.receive(historyPage(entries.slice(1, 2), "c:1"));
      socket.receive(historyPage(entries.slice(0, 1)));

      expect(picturesOf(connection)).toEqual([
        { 1: { source: "a.png", problem: "missing" }, 2: { source: "b.png", picture: SHOWN } },
        "tool",
        { 1: { source: "c.png", problem: "too_many" } },
      ]);
    });

    it("PIC-27: the same picture live and from a page is one", async () => {
      const { socket, connection } = await connected();
      socket.receive(chatIs("answering"));
      const page = historyPage([
        {
          ...text("![a](a.png)", [{ place: 1, source: "a.png", picture: PICTURE }]),
          end: null,
        } as TimelineEntry,
      ]);
      socket.receive(page);
      socket.receive(told(1, "a.png"));
      expect(picturesOf(connection)).toEqual([{ 1: { source: "a.png", picture: SHOWN } }]);
    });
  });

  it("UI-13, SES-11: a request answered on another device can no longer be answered here", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(chatIs("answering"));
    socket.receive(start("m2"));
    socket.receive(request());
    socket.receive(chatIs("waiting"));
    socket.sent.length = 0;

    // The service says only that the chat waits no more; the answer itself may go on for long.
    socket.receive(chatIs("answering"));
    expect(socket.sent).toEqual([{ type: "session.history", session_id: "s1" }]);
    expect(connection.answer("r1", "decline")).toBe(false);
    expect(socket.sent).toHaveLength(1);

    socket.receive(
      historyPage([user("approve: hello"), approval("r1", "allow"), agent("m2", "", null)]),
    );
    expect(answerOf(connection.conversation).items).toEqual([
      { ...OPEN_REQUEST, state: "chosen", chosenOptionId: "allow" },
    ]);
    expect(connection.conversation.canSend).toBe(false);
  });

  it("UI-13: a request answered here is not read again", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(chatIs("answering"));
    socket.receive(start("m2"));
    socket.receive(request());
    socket.receive(chatIs("waiting"));
    connection.answer("r1", "allow");
    socket.receive(chatIs("answering"));
    expect(socket.sent.at(-1)).toMatchObject({ type: "approval.answer" });
  });

  it("UI-24: the note before the first answer after a reconnect is read", async () => {
    const { socket, connection } = await reopened("idle");
    socket.receive(historyPage([user("one")]));
    connection.send("two");
    // A change of another kind does not take the text for answered.
    socket.receive(chatIs("idle"));
    expect(connection.conversation.canSend).toBe(false);

    socket.receive(chatIs("answering"));
    expect(socket.sent.at(-1)).toEqual({ type: "session.history", session_id: "s1" });
    socket.receive(
      historyPage([user("one"), { entry: "note", note: "context_lost", at: AT }, user("two")]),
    );
    expect(connection.conversation.entries.map((entry) => entry.kind)).toEqual([
      "user",
      "notice",
      "user",
    ]);

    // Only once: the next text of this client is followed without the timeline.
    socket.receive(start("m2"));
    socket.receive(end("m2"));
    socket.receive(chatIs("idle"));
    connection.send("three");
    socket.receive(chatIs("answering"));
    expect(socket.sent.at(-1)).toMatchObject({ type: "user.message" });
  });

  it("only the last of two pages asked for is shown", async () => {
    const { socket, connection } = await connected();
    socket.receive(chatIs("answering"));
    socket.receive(chatIs("answering", "sandbox"));
    socket.receive(historyPage([user("old")]));
    expect(connection.conversation.entries).toEqual([]);
    socket.receive(historyPage([user("new")]));
    expect(connection.conversation.entries).toEqual([{ kind: "user", text: "new" }]);
  });
});

describe("trust in the folder", () => {
  const hook: TrustItem = {
    path: "fake-hooks.txt",
    kind: "hook",
    name: "lint",
    change: "new",
    checked: true,
  };
  const text: TrustItem = { path: "FAKE.md", kind: "instructions", change: "new", checked: true };
  const page = (items: TrustItem[], cursor: string | null, fingerprint = "f1") =>
    ({
      type: "folder.trust.page",
      adapter: "fake",
      folder: "/src/project",
      fingerprint,
      unchanged: 2,
      items,
      next_cursor: cursor,
    }) satisfies ProtocolMessage;
  const changed = (trusted: boolean): ProtocolMessage => ({
    type: "folder.trust.changed",
    trusted,
  });
  const shown = { adapter: "fake", folder: "/src/project", unchanged: 2 };
  const nothing = { items: [], unchanged: 0, canTrust: false };

  async function open(trusted: boolean): Promise<Parts> {
    const parts = await connect();
    const message = ready(true, trusted);
    // Without the trust no chat can be created.
    if (trusted) getChat(parts, message);
    else parts.socket.receive(message);
    return parts;
  }

  it("UI-34, UI-36: no text goes out until every page has come and the owner trusts the folder", async () => {
    const { socket, connection } = await open(false);
    expect(socket.sent).toEqual([{ type: "folder.trust.get" }]);
    expect(connection.conversation.trust).toEqual(nothing);
    expect(connection.conversation.canSend).toBe(false);
    expect(connection.send("hi")).toBe(false);
    expect(connection.giveTrust()).toBe(false);

    socket.receive(page([hook], "1"));
    expect(socket.sent.at(-1)).toEqual({ type: "folder.trust.get", cursor: "1" });
    expect(connection.conversation.trust).toEqual({ ...shown, items: [hook], canTrust: false });
    expect(connection.giveTrust()).toBe(false);

    socket.receive(page([text], null));
    expect(connection.conversation.trust).toEqual({
      ...shown,
      items: [hook, text],
      canTrust: true,
    });
    expect(connection.giveTrust()).toBe(true);
    expect(socket.sent.at(-1)).toEqual({
      type: "folder.trust.give",
      adapter: "fake",
      folder: "/src/project",
      fingerprint: "f1",
    });
    // One answer is enough.
    expect(connection.giveTrust()).toBe(false);
    expect(socket.sent).toHaveLength(3);

    socket.receive(changed(true));
    expect(connection.conversation.trust).toBeUndefined();
    expect(connection.conversation.entries).toEqual([]);
    expect(connection.send("hi")).toBe(true);
  });

  it("UI-36: pages of two listings are not put together", async () => {
    const { socket, connection } = await open(false);
    socket.receive(page([hook], "1"));
    socket.receive(page([text], null, "f2"));

    expect(connection.conversation.trust).toEqual(nothing);
    expect(socket.sent.at(-1)).toEqual({ type: "folder.trust.get" });
    socket.receive(page([text], null, "f2"));
    expect(connection.conversation.trust?.items).toEqual([text]);
    expect(connection.conversation.trust?.canTrust).toBe(true);
  });

  it("UI-37: an answer that is out of date reads the question anew and says why", async () => {
    const { socket, connection } = await open(false);
    socket.receive(page([hook], null));
    connection.giveTrust();

    socket.receive({ type: "error", code: "folder_changed", message: "It has changed" });
    expect(connection.conversation.trust).toEqual({
      ...nothing,
      problem: { code: "folder_changed", message: "It has changed" },
    });
    expect(socket.sent.at(-1)).toEqual({ type: "folder.trust.get" });
    socket.receive(page([text], null, "f2"));
    expect(connection.conversation.trust).toEqual({
      ...shown,
      items: [text],
      canTrust: true,
      problem: { code: "folder_changed", message: "It has changed" },
    });
    expect(connection.conversation.entries).toEqual([]);
  });

  it("UI-37: a question that cannot be read shows why and waits for the owner", async () => {
    const { socket, connection } = await open(false);
    expect(connection.askAgain()).toBe(true);
    // The reply to the first reading is not the one to the second.
    socket.receive({ type: "error", code: "folder_changed", message: "Old" });
    expect(connection.conversation.trust).toEqual(nothing);
    socket.receive({ type: "error", code: "adapter_message", message: "FAKE.md cannot be read" });
    expect(connection.conversation.trust).toEqual({
      ...nothing,
      problem: { code: "adapter_message", message: "FAKE.md cannot be read" },
    });
    expect(socket.sent).toHaveLength(2);

    connection.askAgain();
    expect(connection.conversation.trust).toEqual(nothing);
    socket.receive(page([hook], null));
    expect(connection.conversation.trust?.canTrust).toBe(true);

    // With nothing asked, an error without a chat is an entry as before.
    socket.receive({
      type: "error",
      code: "mode_unavailable",
      message: "The mode is not available",
    });
    expect(connection.conversation.entries).toEqual([
      { kind: "error", error: { code: "mode_unavailable", message: "The mode is not available" } },
    ]);
  });

  it("LANG-12: keeps the kind of the item, and an error without a code of an older service", async () => {
    const { socket, connection } = await open(false);
    socket.receive({
      type: "error",
      code: "configuration_item_too_long",
      item_kind: "hook",
      message: "Too long",
    });
    expect(connection.conversation.trust?.problem).toEqual({
      code: "configuration_item_too_long",
      itemKind: "hook",
      message: "Too long",
    });
    connection.askAgain();
    socket.receive({ type: "error", message: "Old words" } as unknown as ProtocolMessage);
    expect(connection.conversation.trust?.problem).toEqual({ message: "Old words" });
  });

  it("UI-37: only the last of two questions asked is shown", async () => {
    const { socket, connection } = await open(false);
    socket.receive(changed(false));
    expect(socket.sent).toHaveLength(2);

    socket.receive(page([hook], null));
    expect(connection.conversation.trust).toEqual(nothing);
    socket.receive(page([text], null, "f2"));
    expect(connection.conversation.trust?.items).toEqual([text]);

    // Another device trusted the folder while this one was reading.
    socket.receive(changed(false));
    socket.receive(changed(true));
    socket.receive(page([hook], "1"));
    expect(connection.conversation.trust).toBeUndefined();
    expect(connection.askAgain()).toBe(false);
    expect(socket.sent).toHaveLength(3);
  });

  it("UI-34: a text that came back because the trust was lost is not in the conversation", async () => {
    const { socket, connection } = await open(true);
    expect(connection.conversation.trust).toBeUndefined();
    connection.send("one");
    socket.receive({ type: "agent.message.end", session_id: "s1", message_id: "m1" });
    connection.send("two");
    socket.receive(changed(false));
    socket.receive({
      type: "error",
      session_id: "s1",
      code: "folder_untrusted",
      message: "Not trusted",
    });

    expect(connection.conversation.entries.map((entry) => entry.kind)).toEqual(["user", "agent"]);
    expect(connection.conversation.returned).toEqual({ id: 1, text: "two" });
    expect(connection.conversation.canStop).toBe(false);

    // The agent lost its session with the trust; the timeline says whether it remembers the chat.
    socket.receive(page([hook], null));
    connection.giveTrust();
    socket.receive(changed(true));
    expect(connection.conversation.canSend).toBe(true);
    connection.send("two");
    socket.receive(chatIs("answering"));
    expect(socket.sent.at(-1)).toEqual({ type: "session.history", session_id: "s1" });
  });

  it("TRUST-5: an answer under way goes on when the trust is lost, and its failure is told", async () => {
    const { socket, connection } = await open(true);
    connection.send("one");
    socket.receive({ type: "agent.message.start", session_id: "s1", message_id: "m1" });
    socket.receive(changed(false));
    expect(connection.conversation.canStop).toBe(true);

    socket.receive({
      type: "error",
      session_id: "s1",
      code: "agent_failed",
      message: "The agent could not answer",
    });
    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "error",
      error: { code: "agent_failed", message: "The agent could not answer" },
    });
    expect(connection.conversation.returned).toBeUndefined();
  });

  it("UI-34: after a lost connection the new one says whether the folder is trusted", async () => {
    const { socket, timers, connection } = await open(false);
    socket.receive(page([hook], null));
    socket.drop(1006);
    expect(connection.conversation.trust?.canTrust).toBe(false);
    expect(connection.askAgain()).toBe(false);

    await timers.fire();
    socket.open();
    socket.receive(ready(true));
    expect(connection.conversation.trust).toBeUndefined();
  });
});

describe("several chats", () => {
  const of = (id: string, state: State = "idle", mode?: string): SessionSummary => ({
    ...summary(state, mode),
    session_id: id,
    title: id,
  });
  const changed = (chat: SessionSummary): ProtocolMessage => ({
    type: "session.changed",
    summary: chat,
  });
  const opened = (chat: SessionSummary): ProtocolMessage => ({
    type: "session.opened",
    session_id: chat.session_id,
    summary: chat,
  });
  const pageOf = (
    id: string,
    entries: TimelineEntry[],
    before: string | null = null,
  ): ProtocolMessage => ({ type: "session.history.page", session_id: id, entries, before });
  const user = (text: string): TimelineEntry => ({ entry: "user", text, at: text + AT });
  const texts = (connection: ServiceConnection): string[] =>
    connection.conversation.entries.map((entry) =>
      entry.kind === "agent" ? entry.id : "text" in entry ? entry.text : entry.kind,
    );

  /** The chat `s1` is shown, and the list has `s2` too. */
  async function two(): Promise<Parts> {
    const parts = await stoppable();
    parts.socket.receive(changed(of("s2")));
    return parts;
  }

  it("UI-5, UI-20: asks for the whole list on every connection", async () => {
    const { socket, timers, connection } = await connect();
    socket.receive(ready());
    expect(socket.lists).toEqual([{ type: "session.list" }]);

    socket.receive({ type: "session.list.page", sessions: [of("s1")], next_cursor: "1" });
    expect(socket.lists.at(-1)).toEqual({ type: "session.list", cursor: "1" });
    socket.receive({ type: "session.list.page", sessions: [of("s2")], next_cursor: null });
    expect(socket.lists).toHaveLength(2);
    expect(connection.chats.list.chats.map((chat) => chat.session_id)).toEqual(["s1", "s2"]);

    socket.drop();
    await timers.fire();
    socket.receive(ready());
    expect(socket.lists.at(-1)).toEqual({ type: "session.list" });
  });

  it("UI-22, SES-12: choosing a chat leaves the other one, stops nothing and shows the timeline", async () => {
    const { socket, connection } = await two();
    connection.send("approve: hello");
    socket.receive(chatIs("answering"));
    socket.receive(start("m1"));
    socket.receive(changed(of("s2", "waiting", "sandbox")));
    socket.sent.length = 0;

    expect(connection.openChat("s2")).toBe(true);

    expect(socket.sent).toEqual([
      { type: "session.close", session_id: "s1" },
      { type: "session.open", session_id: "s2" },
      { type: "session.history", session_id: "s2" },
    ]);
    expect(connection.chats.list.current).toBe("s2");
    expect(connection.conversation).toMatchObject({ entries: [], canSend: false, canStop: false });

    // What still comes of the chat that was left is not shown.
    socket.receive(delta("m1", "late"));
    socket.receive({ type: "error", session_id: "s1", code: "agent_failed", message: "late" });
    socket.receive(opened(of("s2", "idle", "sandbox")));
    socket.receive(pageOf("s2", [user("two")]));
    expect(texts(connection)).toEqual(["two"]);
    expect(connection.conversation.canSend).toBe(true);
    expect(connection.conversation.visit).toBe(1);
    connection.send("more");
    expect(socket.sent.at(-1)).toEqual({
      type: "user.message",
      session_id: "s2",
      text: "more",
      mode_id: "sandbox",
    });
  });

  it("UI-60, UI-61: renames and pins a chat of the list, shown or not", async () => {
    const { socket, timers, connection } = await two();
    socket.sent.length = 0;
    expect(connection.renameChat("s2", "  Release\tnotes\u0085 ")).toBe(true);
    expect(connection.pinChat("s1", true)).toBe(true);
    expect(connection.archiveChat("s2", true)).toBe(true);
    expect(connection.renameChat("s2", " \n ")).toBe(false);
    expect(socket.sent).toEqual([
      { type: "session.rename", session_id: "s2", title: "Release notes" },
      { type: "session.pin.set", session_id: "s1", pinned: true },
      { type: "session.archive.set", session_id: "s2", archived: true },
    ]);

    socket.drop();
    expect(connection.renameChat("s2", "x")).toBe(false);
    expect(connection.pinChat("s2", true)).toBe(false);
    expect(connection.archiveChat("s2", false)).toBe(false);
    expect(timers.waiting).toBe(1);
  });

  it("UI-64: a change that failed is said at the list and disturbs no answer", async () => {
    const { socket, connection } = await two();
    connection.send("hello");
    const before = connection.conversation;
    const refused = (id: string, code: "chat_not_saved" | "chat_archived"): void =>
      socket.receive({ type: "error", session_id: id, code, message: "no" });

    refused("s1", "chat_not_saved");
    expect(connection.chats.list.failure).toEqual({
      sessionId: "s1",
      title: connection.chats.find("s1")?.title,
      error: { code: "chat_not_saved", message: "no" },
    });
    expect(connection.conversation).toEqual(before);
    connection.pinChat("s2", true);
    expect(connection.chats.list.failure).toBeUndefined();
    refused("s2", "chat_archived");
    expect(connection.chats.list.failure?.title).toBe("s2");
    connection.openChat("s2");
    expect(connection.chats.list.failure).toBeUndefined();
  });

  const deleted = (id: string, left = false): ProtocolMessage => ({
    type: "session.deleted",
    session_id: id,
    agent_record_left: left,
  });
  const deleting = (id: string): ProtocolMessage => ({
    type: "error",
    session_id: id,
    code: "chat_deleting",
    message: "no",
  });

  it("UI-63, UI-64: deletes what the question was asked for; only who asked is told of a record left", async () => {
    const { socket, connection } = await two();
    const s2 = of("s2", "waiting");
    expect(connection.deleteChat(s2)).toBe(true);
    expect(socket.sent.at(-1)).toEqual({
      type: "session.delete",
      session_id: "s2",
      state: "waiting",
      last_turn_at: s2.last_turn_at,
    });
    const before = connection.conversation;
    socket.receive(deleted("s2", true));
    expect(connection.chats.find("s2")).toBeUndefined();
    expect(connection.chats.list.recordLeft).toBe("s2");
    expect(connection.conversation).toEqual(before);

    // What is refused because the chat is being deleted does not end the deletion.
    socket.receive(changed(of("s4")));
    connection.deleteChat(of("s4"));
    socket.receive(deleting("s4"));
    expect(connection.chats.list.failure?.sessionId).toBe("s4");
    socket.receive(deleted("s4", true));
    expect(connection.chats.list.recordLeft).toBe("s4");

    socket.receive(changed(of("s3")));
    connection.pinChat("s3", true);
    expect(connection.chats.list).not.toHaveProperty("recordLeft");
    // Another device deleted it.
    socket.receive(deleted("s3", true));
    expect(connection.chats.list).not.toHaveProperty("recordLeft");
    socket.drop();
    expect(connection.deleteChat(s2)).toBe(false);
  });

  it("UI-65: a chat that is deleted while it is shown is left for an empty one that says so", async () => {
    const { socket, connection } = await two();
    const { visit } = connection.conversation;
    const sent = socket.sent.length;
    socket.receive(deleted("s1"));
    expect(connection.conversation).toMatchObject({
      entries: [{ kind: "notice", notice: "deleted" }],
      visit: visit + 1,
      afterDeleted: true,
      canSend: true,
    });
    expect(connection.chats.list).not.toHaveProperty("current");
    // There is nothing to close.
    expect(socket.sent).toHaveLength(sent);
    connection.send("on");
    expect(socket.sent.at(-1)).toMatchObject({ type: "user.message", text: "on" });
    expect(socket.sent.at(-1)).toHaveProperty("draft_id");
    connection.newChat();
    expect(connection.conversation).not.toHaveProperty("afterDeleted");
  });

  it("UI-65: a text the service had not begun to answer comes back when the chat is deleted", async () => {
    const { socket, connection } = await two();
    connection.send("lost?");
    socket.receive(deleted("s1"));
    expect(connection.conversation.returned?.text).toBe("lost?");
    expect(connection.conversation.entries).toEqual([{ kind: "notice", notice: "deleted" }]);
  });

  it("UI-65: a chat that is deleted while it is being opened is left too", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    socket.receive(deleted("s2"));
    socket.receive({ type: "error", session_id: "s2", code: "unknown_chat", message: "no" });
    expect(connection.conversation.entries).toEqual([{ kind: "notice", notice: "deleted" }]);
    connection.openChat("s1");
    socket.receive(opened(of("s1")));
    socket.receive(pageOf("s1", [user("here")]));
    expect(texts(connection)).toEqual(["here"]);
  });

  it("UI-64: chat_deleting is of the conversation for a text or a mode, else of the list", async () => {
    const { socket, connection } = await two();
    socket.receive(deleting("s2"));
    expect(connection.chats.list.failure?.sessionId).toBe("s2");
    connection.pinChat("s1", true);
    socket.receive(deleting("s1"));
    expect(connection.chats.list.failure?.sessionId).toBe("s1");

    connection.chats.forgetOutcome();
    connection.send("too late");
    socket.receive(deleting("s1"));
    expect(connection.chats.list).not.toHaveProperty("failure");
    expect(connection.conversation.returned?.text).toBe("too late");
    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "error",
      error: { code: "chat_deleting", message: "no" },
    });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-22: a chat that is answering takes no text and can be stopped", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    socket.receive(opened(of("s2", "answering")));
    socket.receive(
      pageOf("s2", [{ entry: "agent", message_id: "m9", text: "so far", end: null, at: AT }]),
    );
    expect(connection.conversation).toMatchObject({ canSend: false, canStop: true });

    socket.receive({ type: "agent.message.end", session_id: "s2", message_id: "m9" });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-22: only a chat of the list that is not shown can be chosen, and only while connected", async () => {
    const { socket, connection } = await two();
    expect(connection.openChat("s1")).toBe(false);
    expect(connection.openChat("s9")).toBe(false);
    socket.drop();
    expect(connection.openChat("s2")).toBe(false);
    expect(socket.sent).toEqual([]);
  });

  it("UI-22: going back and forth shows only what came for the last visit", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    connection.openChat("s1");
    connection.openChat("s2");

    // The answers to the first visit.
    socket.receive(opened(of("s2")));
    socket.receive(pageOf("s2", [user("old")]));
    socket.receive({ type: "agent.message.start", session_id: "s2", message_id: "m5" });
    socket.receive(opened(of("s1")));
    socket.receive(pageOf("s1", [user("other")]));
    expect(connection.conversation).toMatchObject({ entries: [], canSend: false });

    socket.receive(opened(of("s2")));
    socket.receive(pageOf("s2", [user("new")]));
    expect(texts(connection)).toEqual(["new"]);
  });

  it("UI-23, UI-16: a new chat is empty, stops nothing, and a second one is not added", async () => {
    const { socket, connection, seen } = await two();
    expect(connection.newChat()).toBe(true);
    expect(socket.sent).toEqual([{ type: "session.close", session_id: "s1" }]);
    expect(connection.conversation).toMatchObject({ entries: [], canSend: true });
    expect(connection.chats.list).not.toHaveProperty("current");

    const { visit } = connection.conversation;
    const before = seen.length;
    expect(connection.newChat()).toBe(false);
    // Only what was typed has to go (UI-18).
    expect(seen).toHaveLength(before + 1);
    expect(connection.conversation.visit).not.toBe(visit);
    expect(socket.sent).toHaveLength(1);
    connection.send("hello");
    expect(socket.sent.at(-1)).toMatchObject({ type: "user.message", text: "hello" });
    expect(socket.sent.at(-1)).toHaveProperty("draft_id");
  });

  it("UI-16, UI-5: a new chat can be started without a connection and stays empty after it", async () => {
    const { socket, timers, connection } = await two();
    socket.drop();
    expect(connection.newChat()).toBe(true);
    await timers.fire();
    socket.receive(ready());
    expect(socket.sent).toEqual([]);
    expect(connection.conversation).toMatchObject({ entries: [], canSend: true });
  });

  it("UI-23: a first text whose chat was left before it had an id goes on in the list", async () => {
    const { socket, connection } = await two();
    connection.newChat();
    connection.send("hello");
    const sent = socket.sent.at(-1);
    const draft = sent && "draft_id" in sent ? sent.draft_id : undefined;
    connection.openChat("s2");
    socket.sent.length = 0;

    socket.receive({ ...opened(of("s3", "answering")), draft_id: draft } as ProtocolMessage);

    expect(socket.sent).toEqual([{ type: "session.close", session_id: "s3" }]);
    expect(connection.chats.list.current).toBe("s2");
    expect(connection.chats.find("s3")?.state).toBe("answering");
    expect(connection.conversation.entries).toEqual([]);
  });

  it("UI-5: a chat that is gone from the service is left, and can be asked for again", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    socket.receive({
      type: "error",
      session_id: "s2",
      code: "unknown_chat",
      message: "Unknown session: s2",
    });
    expect(connection.chats.list).not.toHaveProperty("current");
    expect(connection.openChat("s2")).toBe(false);

    socket.receive(changed(of("s2")));
    connection.openChat("s2");
    socket.receive(opened(of("s2")));
    socket.receive(pageOf("s2", [user("back")]));
    expect(texts(connection)).toEqual(["back"]);
  });

  it("UI-25: loads the pages before, one at a time, above the others", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    expect(connection.loadOlder()).toBe(false);
    socket.receive(opened(of("s2")));
    socket.receive(pageOf("s2", [user("5"), user("6")], "5:0"));
    expect(connection.conversation.hasOlder).toBe(true);

    expect(connection.loadOlder()).toBe(true);
    expect(connection.loadOlder()).toBe(false);
    expect(socket.sent.at(-1)).toEqual({
      type: "session.history",
      session_id: "s2",
      before: "5:0",
    });
    socket.receive(pageOf("s2", [user("3"), user("4")], "3:0"));
    expect(texts(connection)).toEqual(["3", "4", "5", "6"]);
    connection.loadOlder();
    socket.receive(pageOf("s2", [user("1"), user("2")]));
    expect(texts(connection)).toEqual(["1", "2", "3", "4", "5", "6"]);
    expect(connection.conversation).not.toHaveProperty("hasOlder");
    expect(connection.loadOlder()).toBe(false);
  });

  it("UI-67: tells when the timeline is here from its beginning, also while the connection is lost", async () => {
    const { socket, connection } = await two();
    connection.newChat();
    expect(connection.conversation).not.toHaveProperty("fromStart");
    connection.openChat("s2");
    expect(connection.conversation).not.toHaveProperty("fromStart");
    socket.receive(opened(of("s2")));
    expect(connection.conversation).not.toHaveProperty("fromStart");
    socket.receive(pageOf("s2", [user("3")], "3:0"));
    expect(connection.conversation).not.toHaveProperty("fromStart");
    connection.loadOlder();
    socket.receive(pageOf("s2", [user("1"), user("2")]));
    expect(connection.conversation.fromStart).toBe(true);
    socket.drop();
    expect(connection.conversation.fromStart).toBe(true);
  });

  it("UI-67: does not take a timeline that has not come for a whole one", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    socket.receive(opened(of("s2")));
    socket.receive({
      type: "error",
      session_id: "s2",
      code: "timeline_unreadable",
      message: "The timeline of the chat could not be read",
    });
    expect(connection.conversation).not.toHaveProperty("fromStart");

    connection.openChat("s1");
    socket.receive(opened(of("s1")));
    socket.drop();
    expect(connection.conversation).not.toHaveProperty("fromStart");
  });

  it("UI-67: a chat that its first message creates is here from its beginning", async () => {
    const { socket, connection } = await two();
    connection.newChat();
    connection.send("hello");
    const sent = socket.sent.at(-1);
    const draft = sent && "draft_id" in sent ? sent.draft_id : undefined;
    socket.receive({ ...opened(of("s3")), draft_id: draft } as ProtocolMessage);
    expect(connection.conversation.fromStart).toBe(true);
  });

  describe("an answer that begins before the last page", () => {
    const part = (text: string, end: "end" | null = "end", id = "m1"): TimelineEntry => ({
      entry: "agent",
      message_id: id,
      text,
      end,
      at: AT,
    });
    const asked = (socket: FakeSocket): unknown[] =>
      socket.sent.filter((message) => (message as { type: string }).type === "session.history");
    const shown = (connection: ServiceConnection) =>
      connection.conversation.entries.map((entry) =>
        entry.kind === "agent"
          ? [entry.text, entry.beginningMissing ?? false]
          : "text" in entry
            ? entry.text
            : entry.kind,
      );

    async function opening(state: SessionSummary["state"] = "idle"): Promise<Parts> {
      const parts = await two();
      parts.connection.openChat("s2");
      parts.socket.receive(opened(of("s2", state)));
      parts.socket.sent.length = 0;
      return parts;
    }

    it("UI-14: applies a live tool update at the original position on an earlier page", async () => {
      const { socket, connection } = await opening("answering");
      const call = { message_id: "m1", tool_id: "t", kind: "read", title: "read" };
      socket.receive(pageOf("s2", [part("after", null)], "c:1"));
      socket.receive({
        type: "agent.tool",
        session_id: "s2",
        ...call,
        title: "read file",
        status: "done",
      });
      socket.receive({
        type: "agent.message.delta",
        session_id: "s2",
        message_id: "m1",
        text: "wards",
      });
      socket.receive(
        pageOf("s2", [
          user("q"),
          part("before", null),
          { entry: "tool", ...call, status: "running" },
        ]),
      );
      const answer = connection.conversation.entries[1];
      if (answer?.kind !== "agent") throw new Error("missing answer");
      expect(answerParts(answer)).toMatchObject([
        { kind: "text", text: "before", intermediate: true },
        { kind: "tool", toolId: "t", title: "read file", status: "done" },
        { kind: "text", text: "afterwards", intermediate: false },
      ]);
    });

    it("UI-50: does not join pages at a picture, which can have an equal one", async () => {
      const { socket, connection } = await opening("answering");
      const lost = { entry: "picture", message_id: "m1", problem: "missing" } as const;
      socket.receive(pageOf("s2", [user("q"), part("one ", null), lost]));
      socket.receive({
        type: "agent.message.delta",
        session_id: "s2",
        message_id: "m1",
        text: "middle ",
      });
      socket.receive(changed({ ...of("s2", "answering"), mode_id: "sandbox" }));
      socket.receive(pageOf("s2", [lost, part("end", null)], "3:0"));

      // The middle is on an earlier page, which the client knows it does not have.
      expect(shown(connection)).toEqual([["end", true]]);
    });

    it("UI-33, UI-50: loads the beginning across leading mode notices", async () => {
      const { socket, connection } = await opening();
      const mode = { entry: "mode", mode_id: "ask", by: "reset", at: AT } as const;
      socket.receive(pageOf("s2", [mode, part("after")], "c:2"));
      expect(asked(socket)).toEqual([{ type: "session.history", session_id: "s2", before: "c:2" }]);
      expect(shown(connection)).toEqual(["notice", ["after", true]]);
      socket.receive(pageOf("s2", [mode], "c:1"));
      expect(asked(socket).at(-1)).toMatchObject({ before: "c:1" });
      socket.receive(pageOf("s2", [user("q"), part("before")]));
      expect(shown(connection)).toEqual(["q", ["beforeafter", false]]);
      const answer = connection.conversation.entries[1];
      if (answer?.kind !== "agent") throw new Error("missing answer");
      expect(answerParts(answer)).toMatchObject([
        { kind: "text", text: "before" },
        { kind: "notice" },
        { kind: "notice" },
        { kind: "text", text: "after" },
      ]);
    });

    it("UI-50: keeps the end from before a page of mode and tool events", async () => {
      const { socket, connection } = await opening();
      socket.receive(
        pageOf(
          "s2",
          [
            { entry: "mode", mode_id: "ask", by: "reset", at: AT },
            {
              entry: "tool",
              message_id: "m1",
              tool_id: "t",
              kind: "read",
              title: "read",
              status: "done",
            },
          ],
          "c:1",
        ),
      );
      expect(asked(socket)).toHaveLength(1);
      socket.receive(pageOf("s2", [user("q"), part("before")]));
      expect(connection.conversation.entries[1]).toMatchObject({ complete: true, text: "before" });
      expect(connection.conversation.entries[1]).not.toHaveProperty("interrupted");
    });

    it("UI-50: is loaded page by page without the owner, and is whole only then", async () => {
      const { socket, connection } = await opening();
      socket.receive(pageOf("s2", [part("3"), user("next")], "c:3"));
      expect(shown(connection)).toEqual([["3", true], "next"]);
      expect(connection.conversation.canSend).toBe(true);
      expect(connection.loadOlder()).toBe(false);
      expect(asked(socket)).toEqual([{ type: "session.history", session_id: "s2", before: "c:3" }]);

      socket.receive(pageOf("s2", [part("2")], "c:2"));
      expect(shown(connection)).toEqual([["23", true], "next"]);
      expect(asked(socket)).toHaveLength(2);

      socket.receive(pageOf("s2", [user("q"), part("1")], "c:1"));
      expect(shown(connection)).toEqual(["q", ["123", false], "next"]);
      expect(asked(socket)).toHaveLength(2);
      expect(connection.loadOlder()).toBe(true);
    });

    it("UI-50: a whole answer at the start of a page takes one more page", async () => {
      const { socket, connection } = await opening();
      socket.receive(pageOf("s2", [part("a")], "c:1"));
      socket.receive(pageOf("s2", [part("b", "end", "m0")], "c:0"));
      // Now the other answer is the one that may begin before.
      expect(shown(connection)).toEqual([
        ["b", true],
        ["a", false],
      ]);
      socket.receive(pageOf("s2", [user("q")], "c:9"));
      expect(shown(connection)).toEqual(["q", ["b", false], ["a", false]]);
      expect(asked(socket)).toHaveLength(2);
    });

    it("UI-50: a tool call may have earlier text in the same answer", async () => {
      const { socket, connection } = await opening();
      socket.receive(pageOf("s2", [part("a")]));
      expect(shown(connection)).toEqual([["a", false]]);
      connection.newChat();
      connection.openChat("s2");
      socket.receive(opened(of("s2")));
      socket.sent.length = 0;
      const call: TimelineEntry = {
        entry: "tool",
        message_id: "m1",
        tool_id: "t1",
        kind: "read",
        title: "a",
        status: "done",
      };
      socket.receive(pageOf("s2", [call, part("a")], "c:1"));
      expect(shown(connection)).toEqual([["a", true]]);
      expect(asked(socket)).toHaveLength(1);
      socket.receive(pageOf("s2", [user("q"), part("before")]));
      expect(shown(connection)).toEqual(["q", ["beforea", false]]);
    });

    it("UI-50: the end on the previous page also applies to a trailing action", async () => {
      const { socket, connection } = await opening();
      socket.receive(
        pageOf(
          "s2",
          [
            {
              entry: "tool",
              message_id: "m1",
              tool_id: "t",
              kind: "read",
              title: "a",
              status: "done",
            },
          ],
          "c:1",
        ),
      );
      expect(asked(socket)).toHaveLength(1);
      socket.receive(pageOf("s2", [user("q"), part("done")]));
      expect(connection.conversation.entries[1]).toMatchObject({ complete: true, text: "done" });
      expect(connection.conversation.entries[1]).not.toHaveProperty("interrupted");
    });

    it("MD-15, UI-50: a text too long to be rendered is shown at once, and no more is asked", async () => {
      const { socket, connection } = await opening();
      const most = "я".repeat(131_072);
      socket.receive(pageOf("s2", [part(most)], "c:2"));
      expect(shown(connection)).toEqual([[most, true]]);
      expect(asked(socket)).toHaveLength(1);
      socket.receive(pageOf("s2", [part("1")], "c:1"));
      expect(shown(connection)).toEqual([[`1${most}`, false]]);
      expect(asked(socket)).toHaveLength(1);
      expect(connection.loadOlder()).toBe(true);
    });

    it("UI-50: goes on growing meanwhile", async () => {
      const { socket, connection } = await opening("answering");
      socket.receive(pageOf("s2", [part("2", null)], "c:1"));
      socket.receive({
        type: "agent.message.delta",
        session_id: "s2",
        message_id: "m1",
        text: "3",
      });
      expect(shown(connection)).toEqual([["23", true]]);
      socket.receive(pageOf("s2", [user("q"), part("1", null)]));
      expect(shown(connection)).toEqual(["q", ["123", false]]);
    });

    it("UI-50: a repeated first phrase cannot identify the start of a refreshed page", async () => {
      const { socket, connection } = await opening();
      const call: TimelineEntry = {
        entry: "tool",
        message_id: "m1",
        tool_id: "t",
        kind: "read",
        title: "read",
        status: "done",
      };
      socket.receive(pageOf("s2", [user("q"), part("same"), call, part("same")]));
      socket.receive(changed(of("s2", "idle", "sandbox")));
      socket.receive(pageOf("s2", [part("same")], "c:3"));
      expect(asked(socket).at(-1)).toMatchObject({ before: "c:3" });
      socket.receive(pageOf("s2", [user("q"), part("same"), call]));
      expect(shown(connection)).toEqual(["q", ["samesame", false]]);
    });

    it("UI-5, UI-50: starts again after the connection was lost", async () => {
      const { socket, timers, connection } = await opening();
      socket.receive(pageOf("s2", [part("2")], "c:1"));
      socket.drop();
      expect(shown(connection)).toEqual([["2", true]]);
      await timers.fire();
      socket.receive(ready());
      socket.receive(opened(of("s2")));
      socket.sent.length = 0;
      socket.receive(pageOf("s2", [part("2")], "c:1"));
      expect(asked(socket)).toEqual([{ type: "session.history", session_id: "s2", before: "c:1" }]);
      socket.receive(pageOf("s2", [user("q"), part("1")]));
      expect(shown(connection)).toEqual(["q", ["12", false]]);
    });
  });

  it("UI-25: what was loaded stays when the last page is read anew, unless there would be a gap", async () => {
    const { socket, connection } = await two();
    connection.openChat("s2");
    socket.receive(opened(of("s2")));
    const running: TimelineEntry = {
      entry: "tool",
      message_id: "m1",
      tool_id: "t1",
      kind: "read",
      title: "a",
      status: "running",
    };
    socket.receive(pageOf("s2", [user("3"), running], "3:0"));
    connection.loadOlder();
    socket.receive(pageOf("s2", [user("1"), user("2")], "1:0"));

    // Another device writes: the page begins at an entry that is shown, though its status changed since.
    socket.receive(changed(of("s2", "answering")));
    socket.receive(pageOf("s2", [{ ...running, status: "done" }, user("4")], "4:0"));
    expect(texts(connection)).toEqual(["1", "2", "3", "m1", "4"]);
    connection.loadOlder();
    expect(socket.sent.at(-1)).toMatchObject({ before: "1:0" });
    socket.receive(pageOf("s2", [user("0")]));
    expect(texts(connection)).toEqual(["0", "1", "2", "3", "m1", "4"]);

    // So much came that the page begins after all of it.
    socket.receive(changed(of("s2", "idle", "sandbox")));
    socket.receive(pageOf("s2", [user("9")], "9:0"));
    expect(texts(connection)).toEqual(["9"]);
    connection.loadOlder();
    expect(socket.sent.at(-1)).toMatchObject({ before: "9:0" });
  });

  it("UI-26, UI-34: a text that came back in one chat is not the one of another", async () => {
    const { socket, connection } = await two();
    connection.send("one");
    socket.receive({ type: "session.busy", session_id: "s1" });
    expect(connection.conversation.returned).toEqual({ id: 1, text: "one" });

    connection.openChat("s2");
    expect(connection.conversation.returned).toBeUndefined();
    socket.receive(opened(of("s2")));
    socket.receive(pageOf("s2", []));
    connection.send("two");
    socket.receive({ type: "session.busy", session_id: "s2" });
    expect(connection.conversation.returned).toEqual({ id: 2, text: "two" });
  });
});

describe("confirming a new device", () => {
  const request: ProtocolMessage = {
    type: "pairing.request",
    request_id: "p1",
    name: "Chrome on Android",
    address: "100.64.0.7",
    user_agent: "Mozilla/5.0 \\x07",
    check: "KXRT",
    expires_in: 281,
  };
  const NOW = Date.parse("2026-12-23T10:00:00Z");

  afterEach(() => {
    vi.useRealTimers();
  });

  it("UI-52: shows the request with what the new device sent, its address apart and when it ends", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(NOW);
    const { socket, connection } = await connected();

    socket.receive(request);

    expect(connection.conversation.pairingRequest).toEqual({
      requestId: "p1",
      name: "Chrome on Android",
      address: "100.64.0.7",
      userAgent: "Mozilla/5.0 \\x07",
      check: "KXRT",
      endsAt: NOW + 281_000,
      state: "open",
    });
    // The chat goes on as it was.
    expect(connection.conversation.canSend).toBe(true);
  });

  it("UI-53, MSG-23: an answer goes once, and the closing names the device that decided", async () => {
    const { socket, connection } = await connected();
    socket.receive(request);

    expect(connection.answerPairing("p2", true)).toBe(false);
    expect(connection.answerPairing("p1", true)).toBe(true);
    expect(connection.answerPairing("p1", false)).toBe(false);
    expect(socket.sent.at(-1)).toEqual({ type: "pairing.answer", request_id: "p1", confirm: true });
    expect(connection.conversation.pairingRequest?.state).toBe("answered");

    socket.receive({
      type: "pairing.closed",
      request_id: "p1",
      outcome: "confirmed",
      device: "laptop",
    });

    expect(connection.conversation.pairingRequest).toMatchObject({
      state: "closed",
      outcome: "confirmed",
      device: "laptop",
    });
  });

  it("UI-53: a closing of another request changes nothing, and one without a device names none", async () => {
    const { socket, connection } = await connected();
    socket.receive(request);

    socket.receive({ type: "pairing.closed", request_id: "p0", outcome: "expired" });
    expect(connection.conversation.pairingRequest?.state).toBe("open");

    socket.receive({ type: "pairing.closed", request_id: "p1", outcome: "left" });
    expect(connection.conversation.pairingRequest).toMatchObject({
      state: "closed",
      outcome: "left",
    });
    expect(connection.conversation.pairingRequest?.device).toBeUndefined();
    expect(connection.answerPairing("p1", true)).toBe(false);
  });

  it("UI-53: an answer the service rejects closes the request without an entry in the chat", async () => {
    const { socket, connection } = await connected();
    socket.receive(request);
    connection.answerPairing("p1", false);

    socket.receive({
      type: "error",
      code: "pairing_request_closed",
      // LANG-12: what the client does about it depends on the code alone.
      message: "Any words",
    });

    expect(connection.conversation.pairingRequest).toMatchObject({
      state: "closed",
      outcome: "refused",
    });
    expect(connection.conversation.entries.filter((entry) => entry.kind === "error")).toEqual([]);
  });

  it("MSG-22: a request of a connection that is gone is not shown after the reconnect", async () => {
    const { socket, connection, timers } = await connected();
    socket.receive(request);

    socket.drop();
    await timers.fire();

    expect(connection.conversation.pairingRequest).toBeUndefined();
    expect(connection.answerPairing("p1", true)).toBe(false);
  });

  it("UI-54: shows each notice of a paired device as a new one", async () => {
    const { socket, connection } = await connected();
    const notice: ProtocolMessage = {
      type: "pairing.notice",
      name: "phone",
      address: "100.64.0.7",
      at: "2026-12-23T10:00:05Z",
    };

    socket.receive(notice);
    const first = connection.conversation.pairingNotice;
    socket.receive(notice);
    const second = connection.conversation.pairingNotice;

    expect(first).toMatchObject({
      name: "phone",
      address: "100.64.0.7",
      at: "2026-12-23T10:00:05Z",
    });
    expect(second?.id).not.toBe(first?.id);
  });

  it("VIEW-7, CHG-12: the messages of the changes go to their registry, also after a lost connection", async () => {
    const { socket, connection, timers, seen } = await connect();
    // The socket is not open yet: a browser would throw.
    connection.changes.watch(true);
    expect(socket.sent).toEqual([]);
    socket.open();
    socket.receive(ready());
    const told: ChangesChanged = {
      type: "changes.changed",
      revision: "r1",
      state: "ready",
      files: 1,
      untracked: 0,
      hidden_files: 0,
      hidden_folders: 0,
      closed_folders: 0,
      nested: 0,
      recent: 0,
    };
    const entry: ChangedFileEntry = {
      ...{ kind: "file", path: "a", file_id: "0", change: "new", content: "text" },
    };
    const page: ProtocolMessage = {
      ...{ type: "changes.page", revision: "r1", entries: [entry], next_cursor: null },
    };
    socket.sent.length = 0;
    const shown = seen.length;
    socket.receive(told);
    socket.receive(page);
    connection.changes.choose("a");
    socket.receive({
      ...{ type: "changes.file.page", revision: "r1", file_id: "0", next_cursor: null },
      lines: [{ change: "added", text: "one" }],
    } as const);
    expect(connection.changes.changes.chosen?.lines).toEqual([{ change: "added", text: "one" }]);
    expect(socket.sent.map(({ type }) => type)).toEqual(["changes.list", "changes.file"]);

    // Not a word of it is in the conversation.
    socket.receive({ type: "error", code: "unknown_revision", message: "gone" });
    expect(seen).toHaveLength(shown);
    expect(connection.conversation.entries).toEqual([]);

    // The list of this one never comes.
    socket.receive({ ...told, revision: "r2" });
    socket.drop();
    socket.sent.length = 0;
    await timers.fire();
    socket.receive(ready());
    socket.receive({ ...told, revision: "r3" });
    expect(connection.changes.changes.listed?.files).toEqual([entry]);
    expect(socket.sent.map(({ type }) => type)).toEqual(["changes.watch", "changes.list"]);
  });
});
