import { afterEach, describe, expect, it, vi } from "vitest";
import {
  NEW_SESSION_NOTICE,
  ServiceConnection,
  TRUST_SESSION_NOTICE,
  browserSocket,
  serviceUrl,
  toolKind,
  type Conversation,
  type DeviceResponse,
  type SocketEvents,
  type Timers,
} from "./connection";
import type { AgentApprovalRequest, Mode, ProtocolMessage, TrustItem } from "./index";

/** A socket the test drives by hand: it records what the client sends and plays the service. */
class FakeSocket {
  readonly sent: ProtocolMessage[] = [];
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
      send: (data: string) => this.sent.push(JSON.parse(data) as ProtocolMessage),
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

/** A connection that has received its session, as after a normal start. */
async function connected(): Promise<Parts> {
  const parts = await connect();
  parts.socket.open();
  parts.socket.receive({ type: "session.started", session_id: "s1", can_stop: false });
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

  it("UI-1, MSG-3: is connecting until the service names the session, then connected", async () => {
    const { socket, connection } = await connect();
    expect(connection.conversation.state).toBe("connecting");

    // An open socket is not enough: the session comes with session.started.
    socket.open();
    expect(connection.conversation.state).toBe("connecting");

    socket.receive({ type: "session.started", session_id: "s1", can_stop: false });
    expect(connection.conversation.state).toBe("connected");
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

  it("MSG-3: sends nothing before session.started", async () => {
    const { socket, connection } = await connect();
    socket.open();

    expect(connection.send("too early")).toBe(false);

    expect(socket.sent).toEqual([]);
    expect(connection.conversation.entries).toEqual([]);
  });

  it("MSG-3, UI-2: sends the text as user.message of its session and shows it", async () => {
    const { socket, connection } = await connected();

    expect(connection.send("hi")).toBe(true);

    expect(socket.sent).toEqual([{ type: "user.message", session_id: "s1", text: "hi" }]);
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

    socket.receive({ type: "error", session_id: "s1", message: "The agent could not answer" });

    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "error",
      text: "The agent could not answer",
    });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("shows a message it cannot read as an error", async () => {
    const { socket, connection } = await connected();

    socket.receiveRaw("{not json");

    expect(connection.conversation.entries).toEqual([
      { kind: "error", text: "The service sent a message the client cannot read" },
    ]);
  });

  it("ignores user.message from the service: only clients send it", async () => {
    const { socket, connection, seen } = await connected();
    const before = seen.length;

    socket.receive({ type: "user.message", session_id: "s1", text: "echo" });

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

    socket.receive({ type: "session.started", session_id: "s1", can_stop: false });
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

  it("UI-5, WS-6: after any other close checks the device again and reconnects into a new session", async () => {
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

    // The new session joins the old entries; sending goes to the new session.
    socket.open();
    socket.receive({ type: "session.started", session_id: "s2", can_stop: false });
    expect(connection.conversation.state).toBe("connected");
    expect(connection.conversation.canSend).toBe(true);
    connection.send("again");
    expect(socket.sent.at(-1)).toEqual({ type: "user.message", session_id: "s2", text: "again" });
    expect(connection.conversation.entries).toEqual([
      { kind: "user", text: "hi" },
      { kind: "notice", text: NEW_SESSION_NOTICE },
      { kind: "user", text: "again" },
    ]);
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

    // In the new session it stays as it was, above the notice.
    await timers.fire();
    socket.open();
    socket.receive({ type: "session.started", session_id: "s2", can_stop: false });
    expect(connection.conversation.entries.at(-2)).toMatchObject({ id: "m1", interrupted: true });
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

  it("UI-10: announces every new session after the first, and accepts input only once it started", async () => {
    const { socket, timers, connection } = await connected();
    expect(connection.conversation.entries).toEqual([]);

    socket.drop(1006);
    await timers.fire();
    socket.open();
    expect(connection.conversation.canSend).toBe(false);
    expect(connection.conversation.entries).toEqual([]);

    socket.receive({ type: "session.started", session_id: "s2", can_stop: false });
    expect(connection.conversation.entries).toEqual([{ kind: "notice", text: NEW_SESSION_NOTICE }]);
    expect(connection.conversation.canSend).toBe(true);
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

  it("UI-5: counts a socket that closes before its session as a failure, and session.started resets the pause", async () => {
    const { socket, timers } = await connect();

    // The handshake is refused twice: the pauses grow.
    socket.drop(1006);
    await timers.fire();
    socket.drop(1006);
    await timers.fire();
    expect(timers.delays).toEqual([1000, 2000]);

    // A session starts, then drops: the pause starts from one second again.
    socket.open();
    socket.receive({ type: "session.started", session_id: "s1", can_stop: false });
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

    socket.receive({ type: "session.started", session_id: "s9", can_stop: false });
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
  parts.socket.open();
  parts.socket.receive({ type: "session.started", session_id: "s1", can_stop: true });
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

    expect(answerOf(connection.conversation).items.map((item) => item.toolKind)).toEqual([
      "other",
      "other",
    ]);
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
    expect(socket.sent.at(-1)).toEqual({ type: "user.message", session_id: "s1", text: "again" });
  });

  it("MSG-9: an error during the answer closes its open requests", async () => {
    const { socket, connection } = await connected();
    connection.send("approve: hello");
    socket.receive(start("m2"));
    socket.receive(request());

    socket.receive({ type: "error", session_id: "s1", message: "The agent could not answer" });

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
    socket.receive({ type: "session.started", session_id: "s2", can_stop: false });
    connection.send("hi");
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
  const ask: Mode = {
    id: "ask",
    label: "Ask",
    description: "Asks.",
    unasked: ["read_command"],
    decides: "owner",
    bounded_by: "os_sandbox",
    safe: true,
    available: true,
  };
  const sandbox: Mode = { ...ask, id: "sandbox", label: "Sandbox", safe: false };
  const full: Mode = {
    ...ask,
    id: "full",
    label: "Full",
    available: false,
    unavailable_because: "home_folder",
  };
  const ready: ProtocolMessage = {
    type: "service.ready",
    can_stop: true,
    markdown_version: "1.0",
    modes: [ask, sandbox, full],
    new_chat_mode: "ask",
  };
  const changedTo = (mode: string, session = "s1"): ProtocolMessage => ({
    type: "session.changed",
    summary: {
      session_id: session,
      title: "",
      created_at: "2026-12-19T10:00:00Z",
      last_turn_at: "2026-12-19T10:00:00Z",
      state: "idle",
      mode_id: mode,
    },
  });
  const error = (message: string): ProtocolMessage => ({
    type: "error",
    session_id: "s1",
    message,
  });

  async function connectWithModes(): Promise<Parts> {
    const parts = await connect();
    parts.socket.receive(ready);
    parts.socket.receive({ type: "session.started", session_id: "s1", can_stop: true });
    return parts;
  }

  it("UI-27: a new chat is in the mode of service.ready, and every text carries it", async () => {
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
    socket.receive(changedTo("sandbox"));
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
    socket.receive(changedTo("sandbox"));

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

    socket.receive({ type: "settings.changed", new_chat_mode: "sandbox" });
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
    socket.receive({ type: "error", message: "The mode of new chats could not be saved" });

    expect(connection.conversation.entries.at(-1)).toMatchObject({ kind: "error" });
    expect(connection.conversation).toMatchObject({ canSend: false, canStop: true });
    expect(connection.setMode("sandbox")).toBe(false);
  });

  it("SES-27: a new connection starts in the mode of a new chat again", async () => {
    const { socket, timers, connection } = await connectWithModes();
    connection.setMode("sandbox");
    socket.receive(changedTo("sandbox", "another"));
    expect(connection.conversation.mode?.current.id).toBe("ask");
    socket.receive(changedTo("sandbox"));

    socket.drop();
    await timers.fire();
    socket.receive(ready);
    socket.receive({ type: "session.started", session_id: "s2", can_stop: true });
    expect(connection.conversation.mode?.current.id).toBe("ask");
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
    parts.socket.receive({
      type: "service.ready",
      can_stop: true,
      markdown_version: "1.0",
      folder_trusted: trusted,
    });
    parts.socket.receive({ type: "session.started", session_id: "s1", can_stop: true });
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

    socket.receive({ type: "error", message: "It has changed" });
    expect(connection.conversation.trust).toEqual({ ...nothing, problem: "It has changed" });
    expect(socket.sent.at(-1)).toEqual({ type: "folder.trust.get" });
    socket.receive(page([text], null, "f2"));
    expect(connection.conversation.trust).toEqual({
      ...shown,
      items: [text],
      canTrust: true,
      problem: "It has changed",
    });
    expect(connection.conversation.entries).toEqual([]);
  });

  it("UI-37: a question that cannot be read shows why and waits for the owner", async () => {
    const { socket, connection } = await open(false);
    expect(connection.askAgain()).toBe(true);
    // The reply to the first reading is not the one to the second.
    socket.receive({ type: "error", message: "Old" });
    expect(connection.conversation.trust).toEqual(nothing);
    socket.receive({ type: "error", message: "FAKE.md cannot be read" });
    expect(connection.conversation.trust).toEqual({
      ...nothing,
      problem: "FAKE.md cannot be read",
    });
    expect(socket.sent).toHaveLength(2);

    connection.askAgain();
    expect(connection.conversation.trust).toEqual(nothing);
    socket.receive(page([hook], null));
    expect(connection.conversation.trust?.canTrust).toBe(true);

    // With nothing asked, an error without a chat is an entry as before.
    socket.receive({ type: "error", message: "The mode is not available" });
    expect(connection.conversation.entries).toEqual([
      { kind: "error", text: "The mode is not available" },
    ]);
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
    socket.receive({ type: "error", session_id: "s1", message: "Not trusted" });

    expect(connection.conversation.entries.map((entry) => entry.kind)).toEqual(["user", "agent"]);
    expect(connection.conversation.returned).toEqual({ id: 1, text: "two" });
    expect(connection.conversation.canStop).toBe(false);

    // The agent lost its session with the trust, and the owner is told once it is back.
    socket.receive(page([hook], null));
    connection.giveTrust();
    socket.receive(changed(true));
    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "notice",
      text: TRUST_SESSION_NOTICE,
    });
    expect(connection.conversation.canSend).toBe(true);
  });

  it("TRUST-5: an answer under way goes on when the trust is lost, and its failure is told", async () => {
    const { socket, connection } = await open(true);
    connection.send("one");
    socket.receive({ type: "agent.message.start", session_id: "s1", message_id: "m1" });
    socket.receive(changed(false));
    expect(connection.conversation.canStop).toBe(true);

    socket.receive({ type: "error", session_id: "s1", message: "The agent could not answer" });
    expect(connection.conversation.entries.at(-1)).toEqual({
      kind: "error",
      text: "The agent could not answer",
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
    socket.receive({
      type: "service.ready",
      can_stop: true,
      markdown_version: "1.0",
      folder_trusted: true,
    });
    expect(connection.conversation.trust).toBeUndefined();
  });
});
