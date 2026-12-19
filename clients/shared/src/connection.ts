import type {
  AgentApprovalRequest,
  AgentTool,
  ApprovalAnswer,
  ApprovalOption,
  CrawdadProtocolMessage as ProtocolMessage,
  FolderTrustGet,
  FolderTrustGive,
  FolderTrustPage,
  Mode,
  NoteEntry,
  ServiceReady,
  SessionHistory,
  SessionHistoryPage,
  SessionModeSet,
  SessionOpen,
  SessionSummary,
  SettingsNewChatModeSet,
  TimelineEntry,
  TrustItem,
  TurnStop,
  UserMessage,
} from "./generated/protocol";

/** What a socket reports to the connection. */
export interface SocketEvents {
  open(): void;
  /** One text frame from the service. */
  message(data: string): void;
  /** The WebSocket close code; 4001 means the service revoked this device. */
  close(code: number): void;
}

/** The part of a socket the connection uses. */
export interface Socket {
  send(data: string): void;
  close(): void;
}

/** Opens a socket to `url` and reports its events; tests pass a fake one. */
export type SocketFactory = (url: string, events: SocketEvents) => Socket;

/** The part of a `fetch` response the device check reads. */
export interface DeviceResponse {
  status: number;
}

/** Sends `GET /device`; tests pass a fake one. */
export type DeviceFetch = (url: string, init: RequestInit) => Promise<DeviceResponse>;

/** The timers the reconnect pauses use; tests pass ones they fire by hand. */
export interface Timers {
  setTimeout(callback: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
}

/** What the connection needs from the outside world; each part defaults to the browser's. */
export interface ConnectionDependencies {
  socket?: SocketFactory;
  fetch?: DeviceFetch;
  timers?: Timers;
}

/**
 * `connecting` until the service says that it is ready; `lost` after a close, while reconnecting; `unpaired` when the
 * service does not know this device (the page asks for a pairing code); `revoked` after close code
 * 4001; `wrong_address` when the service refuses the page for its `Origin` or `Host` (`UI-1`): it was
 * not opened at the address the service prints. In `unpaired`, `revoked` and `wrong_address` the
 * connection stops until `start()` is called again.
 */
export type ConnectionState =
  "connecting" | "connected" | "lost" | "unpaired" | "revoked" | "wrong_address";

/** The states in which the connection has stopped and waits for `start()`. */
type HaltedState = "unpaired" | "revoked" | "wrong_address";

/** What a tool call does (`MSG-15`); a kind the client does not know is `other` (`UI-14`). */
export type ToolKind =
  "read" | "edit" | "delete" | "move" | "search" | "execute" | "think" | "fetch" | "other";

const TOOL_KINDS: readonly string[] = [
  "read",
  "edit",
  "delete",
  "move",
  "search",
  "execute",
  "think",
  "fetch",
  "other",
];

/** The kind a client shows: one it knows, or `other` (`UI-14`). */
export function toolKind(kind: string): ToolKind {
  return TOOL_KINDS.includes(kind) ? (kind as ToolKind) : "other";
}

/** One tool call of the agent, updated in place by later `agent.tool` with its `tool_id` (`UI-14`). */
export interface ToolCallItem {
  kind: "tool";
  toolId: string;
  toolKind: ToolKind;
  title: string;
  status: AgentTool["status"];
}

/**
 * One request for approval (`MSG-16`). It is `open` until the owner chooses an option (`chosen`, with
 * `chosenOptionId`), or until it is closed otherwise: by `agent.approval.closed` or the end of its answer
 * (`MSG-17`). Only an open request can be answered (`UI-13`).
 */
export interface RequestItem {
  kind: "request";
  requestId: string;
  toolId?: string;
  toolKind: ToolKind;
  title: string;
  details: string;
  options: readonly ApprovalOption[];
  state: "open" | "chosen" | "closed";
  chosenOptionId?: string;
}

/** What an answer holds besides its text, in the order it arrived. */
export type AnswerItem = ToolCallItem | RequestItem;

/**
 * One line of the conversation. An answer holds its tool calls and requests in `items` (`UI-12`,
 * `UI-14`). An answer that was cut off or failed is `interrupted` and never grows again (`UI-9`,
 * `UI-24`); one that was stopped is `stopped` (`UI-15`). A `notice` is a note of the service or a change
 * of the mode (`UI-24`, `UI-33`).
 */
export type ConversationEntry =
  | { kind: "user"; text: string }
  | {
      kind: "agent";
      id: string;
      text: string;
      items: AnswerItem[];
      complete: boolean;
      interrupted?: true;
      stopped?: true;
    }
  | { kind: "error"; text: string }
  | { kind: "notice"; text: string };

type AgentEntry = Extract<ConversationEntry, { kind: "agent" }>;

/** What a note of the timeline says (`UI-24`). */
export const NOTES: Readonly<Record<NoteEntry["note"], string>> = {
  context_lost: "The agent does not remember the messages above.",
  interrupted: "The answer was interrupted when the service stopped.",
  no_client: "Stopped: no client was connected.",
  device_revoked: "Stopped: the device that started it was unpaired.",
};

/** Shown when the session of the chat is held by another program (`UI-26`). */
export const BUSY_NOTICE = "This chat is open elsewhere. The text was not sent.";

/** Shown when the connection went before the service had answered the first text of a new chat. */
export const FIRST_TEXT_LOST =
  "The connection was lost before the service answered. The text may not have been sent.";

/** The modes of the agent and the one of the chat (`UI-27`, `UI-28`). */
export interface ChatMode {
  /** In the order of `service.ready`. */
  modes: readonly Mode[];
  /** The mode of the next text. */
  current: Mode;
  /** The mode of the answer under way, when it is another one (`UI-30`). */
  answering?: Mode;
  /** The mode a new chat with this agent in this folder starts in (`UI-32`). */
  newChat: Mode;
  /** The chat has no text yet, so it is in the mode of a new chat and has none of its own (`UI-27`). */
  empty?: true;
}

/** What the owner is asked before the agent works in the folder (`UI-35`). */
export interface TrustQuestion {
  /** The adapter and the folder; absent until the first page has arrived. */
  adapter?: string;
  folder?: string;
  /** Of every page so far, in the order of the service. */
  items: readonly TrustItem[];
  /** How many more items are as the owner trusted them before. */
  unchanged: number;
  /** Every page has arrived, and no answer is on its way: the owner can trust the folder (`UI-36`). */
  canTrust: boolean;
  /** Why the last answer was not taken, or, without `adapter`, why there is nothing to show (`UI-37`). */
  problem?: string;
}

/** Everything a client shows; a new object on every change. */
export interface Conversation {
  state: ConnectionState;
  entries: readonly ConversationEntry[];
  /** Connected and not waiting for an answer. */
  canSend: boolean;
  /** Connected, waiting for an answer, and the agent can stop it (`UI-15`): the page shows **Stop**. */
  canStop: boolean;
  /** Absent until the service has told the modes. */
  mode?: ChatMode;
  /** There while the owner does not trust the folder; no text can be sent then (`UI-34`). */
  trust?: TrustQuestion;
  /** The last text the service gave back, such as when the trust was lost; `id` tells two of them apart. */
  returned?: { id: number; text: string };
}

/** Where the page came from, such as `location`. */
export interface PageLocation {
  protocol: string;
  host: string;
}

/** The WebSocket address of the service that served the page: `wss://` for an `https:` page. */
export function serviceUrl(page: PageLocation): string {
  const scheme = page.protocol === "https:" ? "wss" : "ws";
  return `${scheme}://${page.host}/ws`;
}

/** A socket over the browser's WebSocket. Binary frames are not part of the protocol and are dropped. */
export function browserSocket(url: string, events: SocketEvents): Socket {
  const ws = new WebSocket(url);
  ws.onopen = () => events.open();
  ws.onmessage = (event: { data: unknown }) => {
    if (typeof event.data === "string") events.message(event.data);
  };
  ws.onclose = (event: { code: number }) => events.close(event.code);
  return {
    send: (data) => ws.send(data),
    close: () => ws.close(),
  };
}

const browserFetch: DeviceFetch = (url, init) => fetch(url, init);

const browserTimers: Timers = {
  setTimeout: (callback, ms) => setTimeout(callback, ms),
  clearTimeout: (handle) => clearTimeout(handle as Parameters<typeof clearTimeout>[0]),
};

/** The service closes a socket with this code when it revokes the device. */
const CLOSE_UNPAIRED = 4001;
const FIRST_PAUSE_MS = 1000;
const LONGEST_PAUSE_MS = 30_000;

/**
 * The client side of the conversation with the service. `start()` checks the device key with
 * `GET /device`, then opens the WebSocket; after a close it checks and reconnects with growing pauses
 * and shows the chat again from its timeline (`UI-5`). Joins the parts of each answer by `message_id`
 * and tells subscribers about every change.
 *
 * It shows one chat: an empty one, which is the client's alone (`UI-23`), until the first text gets it an
 * id. The service sends what the clients are not told as it happens — texts from other devices, notes,
 * changes of the mode — only in pages of the timeline, so the last page is read anew when there may be some.
 */
export class ServiceConnection {
  private readonly url: string;
  private readonly openSocket: SocketFactory;
  private readonly fetchDevice: DeviceFetch;
  private readonly timers: Timers;
  private readonly listeners = new Set<(conversation: Conversation) => void>();
  private socket: Socket | undefined;
  /** The chat that is shown; undefined while it is empty. */
  private sessionId: string | undefined;
  /** The id the first text of the empty chat was sent with, until the service names the chat. */
  private draftId: string | undefined;
  private drafts = 0;
  /** The last summary of the chat that came. */
  private summary: SessionSummary | undefined;
  /** The chat is asked for again, and the service has not said that it is open. */
  private unconfirmed = false;
  /** The chat is opened again, and its timeline has not come yet (`UI-5`). */
  private opening = false;
  /** The pages of the timeline asked for and not here yet; `older` ones go above the others. */
  private pagesAsked: Array<"last" | "older"> = [];
  private timeline: readonly TimelineEntry[] = [];
  /** A text of this client that no answer has started for yet. */
  private unanswered: string | undefined;
  /** The service may put a note before the next answer, as after the chat was opened again. */
  private mayGetNote = false;
  private state: ConnectionState = "connecting";
  private entries: ConversationEntry[] = [];
  private waitingForAnswer = false;
  /** What `service.ready` said (`MSG-3`). */
  private agentCanStop = false;
  private modes: readonly Mode[] = [];
  private modeId: string | undefined;
  private newChatModeId: string | undefined;
  /** The mode of the answer under way. */
  private answerModeId: string | undefined;
  /** The mode of the option the owner chose in a request: the answer goes on in it (`SES-33`). */
  private chosenModeId: string | undefined;
  /** A change of the mode the service has not confirmed; `refused` once an `error` came instead. */
  private modeRequest: { id: string; refused: boolean } | undefined;
  /** What the owner is asked while the folder is not trusted. */
  private question: TrustQuestion | undefined;
  private fingerprint: string | undefined;
  /** The messages about trust the service has not answered yet; it answers them in order. */
  private trustRequests: Array<"get" | "give"> = [];
  private returned: Conversation["returned"];
  private running = false;
  /** Bumped on every stop, so a device check or a socket of an earlier run is ignored. */
  private run = 0;
  private retry: unknown;
  private pauseMs = FIRST_PAUSE_MS;

  constructor(page: PageLocation, dependencies: ConnectionDependencies = {}) {
    this.url = serviceUrl(page);
    this.openSocket = dependencies.socket ?? browserSocket;
    this.fetchDevice = dependencies.fetch ?? browserFetch;
    this.timers = dependencies.timers ?? browserTimers;
  }

  /** Connects, unless already running; also the way back after pairing in `unpaired` or `revoked`. */
  start(): void {
    if (this.running) return;
    this.running = true;
    this.pauseMs = FIRST_PAUSE_MS;
    if (this.state === "unpaired" || this.state === "revoked" || this.state === "wrong_address") {
      this.state = "connecting";
      this.changed();
    }
    void this.checkAndConnect(this.run);
  }

  get conversation(): Conversation {
    const conversation: Conversation = {
      state: this.state,
      entries: this.entries.map(copy),
      // A text carries the mode the owner sees, so it waits until a change of it is confirmed (`SES-30`).
      canSend:
        this.state === "connected" &&
        !this.opening &&
        !this.waitingForAnswer &&
        !this.changingMode &&
        this.question === undefined,
      canStop: this.state === "connected" && this.waitingForAnswer && this.agentCanStop,
    };
    if (this.question) {
      conversation.trust = {
        ...this.question,
        canTrust: this.question.canTrust && this.state === "connected",
      };
    }
    if (this.returned) conversation.returned = this.returned;
    const empty = this.sessionId === undefined;
    const current = this.mode(empty ? this.newChatModeId : this.modeId);
    if (current) {
      conversation.mode = {
        modes: this.modes,
        current,
        newChat: this.mode(this.newChatModeId) ?? current,
      };
      if (empty) conversation.mode.empty = true;
      const answering = this.waitingForAnswer ? this.mode(this.answerModeId) : undefined;
      if (answering && answering !== current) conversation.mode.answering = answering;
    }
    return conversation;
  }

  private mode(id: string | undefined): Mode | undefined {
    return this.modes.find((mode) => mode.id === id);
  }

  private get changingMode(): boolean {
    return this.modeRequest !== undefined && !this.modeRequest.refused;
  }

  /** Calls `listener` on every change; returns the function that stops it. */
  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Sends `text` to the agent; false, and nothing sent, when the conversation cannot take it now. */
  send(text: string): boolean {
    if (!this.conversation.canSend) return false;
    let message: UserMessage;
    if (this.sessionId === undefined) {
      // The first text of an empty chat (`UI-23`).
      this.draftId = `draft-${++this.drafts}`;
      this.modeId = this.newChatModeId;
      message = { type: "user.message", draft_id: this.draftId, text };
    } else {
      message = { type: "user.message", session_id: this.sessionId, text };
    }
    if (this.modeId !== undefined) message.mode_id = this.modeId;
    this.answerModeId = this.modeId;
    this.socket?.send(JSON.stringify(message));
    this.entries.push({ kind: "user", text });
    this.unanswered = text;
    this.waitingForAnswer = true;
    this.changed();
    return true;
  }

  /**
   * Sends the owner's choice for an open request (`UI-13`): the request is then `chosen` and cannot be
   * answered again. False, and nothing sent, when the request is not open, the option is not one of
   * its options, or there is no session.
   */
  answer(requestId: string, optionId: string): boolean {
    const request = this.request(requestId);
    if (request?.state !== "open" || this.sessionId === undefined || this.state !== "connected") {
      return false;
    }
    const option = request.options.find((item) => item.id === optionId);
    if (!option) return false;
    this.chosenModeId = option.mode_id;
    const message: ApprovalAnswer = {
      type: "approval.answer",
      session_id: this.sessionId,
      request_id: requestId,
      option_id: optionId,
    };
    this.socket?.send(JSON.stringify(message));
    request.state = "chosen";
    request.chosenOptionId = optionId;
    this.changed();
    return true;
  }

  /** Sends `turn.stop` (`UI-15`); false, and nothing sent, when **Stop** is not shown. */
  stop(): boolean {
    if (!this.conversation.canStop || this.sessionId === undefined) return false;
    const message: TurnStop = { type: "turn.stop", session_id: this.sessionId };
    this.socket?.send(JSON.stringify(message));
    return true;
  }

  /**
   * Asks the service for another mode of the chat, for the texts to come (`UI-28`); the conversation
   * shows it once the service confirms. False, and nothing sent, when the mode is not one the owner can
   * choose now, or the chat is empty: that one is in the mode of a new chat. A free mode is for the caller
   * to confirm first (`UI-29`).
   */
  setMode(modeId: string): boolean {
    if (this.sessionId === undefined || this.state !== "connected" || this.changingMode) {
      return false;
    }
    if (modeId === this.modeId || !this.mode(modeId)?.available) return false;
    const message: SessionModeSet = {
      type: "session.mode.set",
      session_id: this.sessionId,
      mode_id: modeId,
    };
    this.modeRequest = { id: modeId, refused: false };
    this.socket?.send(JSON.stringify(message));
    this.changed();
    return true;
  }

  /**
   * Asks the service for another mode of new chats (`UI-32`); it changes no chat, and the conversation shows
   * it once the service confirms. False, and nothing sent, as with `setMode`.
   */
  setNewChatMode(modeId: string): boolean {
    if (this.state !== "connected") return false;
    if (modeId === this.newChatModeId || !this.mode(modeId)?.available) return false;
    const message: SettingsNewChatModeSet = { type: "settings.new_chat_mode.set", mode_id: modeId };
    this.socket?.send(JSON.stringify(message));
    return true;
  }

  /** Sends that the owner trusts what is shown (`UI-36`); false, and nothing sent, when it is not whole. */
  giveTrust(): boolean {
    const trust = this.conversation.trust;
    if (!this.question || !trust?.canTrust) return false;
    const { adapter, folder } = trust;
    if (adapter === undefined || folder === undefined || this.fingerprint === undefined) {
      return false;
    }
    const message: FolderTrustGive = {
      type: "folder.trust.give",
      adapter,
      folder,
      fingerprint: this.fingerprint,
    };
    this.trustRequests.push("give");
    this.question.canTrust = false;
    this.socket?.send(JSON.stringify(message));
    this.changed();
    return true;
  }

  /** Reads the question again, such as after a failure (`UI-37`); false when there is none. */
  askAgain(): boolean {
    if (!this.question || this.state !== "connected") return false;
    this.ask();
    this.changed();
    return true;
  }

  /** Closes the socket and stops reconnecting. */
  close(): void {
    this.stopRunning();
    this.socket?.close();
    this.socket = undefined;
  }

  private stopRunning(): void {
    this.running = false;
    this.run++;
    if (this.retry !== undefined) this.timers.clearTimeout(this.retry);
    this.retry = undefined;
  }

  /** Asks the service whether it knows this device, then opens the socket or decides what is next. */
  private async checkAndConnect(run: number): Promise<void> {
    let status: number | undefined;
    try {
      const response = await this.fetchDevice("/device", {
        method: "GET",
        credentials: "include",
        cache: "no-store",
      });
      status = response.status;
    } catch {
      // The service cannot be reached: the same as a 5xx, tried again later.
    }
    if (run !== this.run) return;
    if (status === 200) {
      this.connect(run);
    } else if (status === 401) {
      this.halt("unpaired");
    } else if (status === 403) {
      // Origin or Host do not match: trying again cannot help, the page must be opened elsewhere.
      this.halt("wrong_address");
    } else {
      this.scheduleRetry(run);
    }
  }

  private connect(run: number): void {
    const socket = this.openSocket(this.url, {
      open: () => {},
      message: (data) => {
        if (this.socket === socket) this.receive(data);
      },
      close: (code) => {
        if (this.socket === socket) this.closed(code, run);
      },
    });
    this.socket = socket;
  }

  private closed(code: number, run: number): void {
    this.socket = undefined;
    if (this.draftId !== undefined) {
      this.entries.push({ kind: "error", text: FIRST_TEXT_LOST });
      this.draftId = undefined;
    }
    this.unanswered = undefined;
    this.opening = false;
    this.pagesAsked = [];
    this.waitingForAnswer = false;
    this.agentCanStop = false;
    this.modeRequest = undefined;
    this.chosenModeId = undefined;
    this.trustRequests = [];
    // The events of this socket are ignored from now on, so an unfinished answer cannot grow again,
    // and its requests can no longer be answered.
    this.interruptAnswers();
    if (code === CLOSE_UNPAIRED) {
      this.halt("revoked");
      return;
    }
    this.state = "lost";
    this.changed();
    this.scheduleRetry(run);
  }

  /** Stops in a state only `start()` leaves: no socket, no retries. */
  private halt(state: HaltedState): void {
    this.stopRunning();
    this.state = state;
    this.changed();
  }

  private scheduleRetry(run: number): void {
    const pause = this.pauseMs;
    this.pauseMs = Math.min(pause * 2, LONGEST_PAUSE_MS);
    this.retry = this.timers.setTimeout(() => {
      this.retry = undefined;
      void this.checkAndConnect(run);
    }, pause);
  }

  private receive(data: string): void {
    let message: ProtocolMessage;
    try {
      message = JSON.parse(data) as ProtocolMessage;
    } catch {
      this.entries.push({
        kind: "error",
        text: "The service sent a message the client cannot read",
      });
      this.changed();
      return;
    }
    switch (message.type) {
      case "service.ready":
        this.ready(message);
        break;
      case "session.opened":
        if (message.draft_id === undefined) {
          if (message.session_id !== this.sessionId) return;
          this.modeId = message.summary.mode_id ?? this.modeId;
          this.unconfirmed = false;
        } else {
          if (message.draft_id !== this.draftId) return;
          this.draftId = undefined;
          this.sessionId = message.session_id;
        }
        this.summary = message.summary;
        break;
      case "session.history.page":
        if (message.session_id !== this.sessionId) return;
        this.historyPage(message);
        break;
      case "session.changed":
        if (message.summary.session_id !== this.sessionId) return;
        this.summaryChanged(message.summary);
        break;
      case "session.busy":
        if (message.session_id !== this.sessionId) return;
        this.takeBackText();
        this.entries.push({ kind: "notice", text: BUSY_NOTICE });
        break;
      case "settings.changed":
        this.newChatModeId = message.new_chat_mode;
        break;
      case "folder.trust.page":
        this.trustPage(message);
        break;
      case "folder.trust.changed":
        this.trustChanged(message.trusted);
        break;
      case "agent.message.start":
        this.unanswered = undefined;
        this.waitingForAnswer = true;
        this.agentEntry(message.message_id);
        break;
      case "agent.message.delta":
        this.agentEntry(message.message_id).text += message.text;
        break;
      case "agent.message.end":
        this.finish(this.agentEntry(message.message_id));
        break;
      case "agent.message.stopped": {
        const entry = this.agentEntry(message.message_id);
        entry.stopped = true;
        this.finish(entry);
        break;
      }
      case "agent.tool":
        this.tool(message);
        break;
      case "agent.approval.request":
        this.requested(message);
        break;
      case "agent.approval.closed": {
        const request = this.request(message.request_id);
        if (request?.state === "open") request.state = "closed";
        break;
      }
      case "error": {
        const ofNoChat = message.session_id === undefined && message.draft_id === undefined;
        if (ofNoChat && this.trustRequests.length > 0) {
          this.trustFailed(message.message);
          break;
        }
        if (message.draft_id !== undefined) {
          if (message.draft_id !== this.draftId) return;
          // There is no chat: it stays empty, and the next text starts one anew.
          this.draftId = undefined;
        }
        if (message.session_id !== undefined) {
          if (message.session_id !== this.sessionId) return;
          if (this.opening) {
            // Without its timeline the chat stays as it was shown; one the service does not have is left.
            if (this.unconfirmed) this.sessionId = undefined;
            this.unconfirmed = false;
            this.opening = false;
            this.pagesAsked = [];
          }
        }
        if (!ofNoChat && this.question && this.takeBackText()) break;
        this.entries.push({ kind: "error", text: message.message });
        // Not about the chat, such as a refused setting: an answer or a change of its mode goes on.
        if (ofNoChat) break;
        if (this.modeRequest && !this.modeRequest.refused && this.waitingForAnswer) {
          // Taken as the answer to the change of the mode; modeChanged() tells when it was not.
          this.modeRequest.refused = true;
          break;
        }
        this.modeRequest = undefined;
        this.answerFailed();
        break;
      }
      default:
        // Only clients send the others, or this client has no use for them yet.
        return;
    }
    this.changed();
  }

  private ready(message: ServiceReady): void {
    this.state = "connected";
    this.pauseMs = FIRST_PAUSE_MS;
    this.agentCanStop = message.can_stop;
    this.modes = message.modes ?? [];
    this.newChatModeId = message.new_chat_mode;
    this.question = undefined;
    if (message.folder_trusted === false) this.ask();
    if (this.sessionId !== undefined) this.openAgain(this.sessionId);
  }

  /** The chat is shown from its timeline once the last page of it is here (`UI-5`). */
  private openAgain(sessionId: string): void {
    const message: SessionOpen = { type: "session.open", session_id: sessionId };
    this.socket?.send(JSON.stringify(message));
    this.unconfirmed = true;
    this.opening = true;
    this.mayGetNote = true;
    this.askForPage();
  }

  /** Asks for the last page of the timeline, or the one before `before`. */
  private askForPage(before?: string): void {
    if (this.sessionId === undefined) return;
    const message: SessionHistory = { type: "session.history", session_id: this.sessionId };
    if (before !== undefined) message.before = before;
    this.pagesAsked.push(before === undefined ? "last" : "older");
    this.socket?.send(JSON.stringify(message));
  }

  private historyPage(page: SessionHistoryPage): void {
    const asked = this.pagesAsked.shift();
    // Another last page is on its way: it has what came meanwhile.
    if (this.pagesAsked.includes("last")) return;
    this.timeline = asked === "older" ? [...page.entries, ...this.timeline] : page.entries;
    const answering = this.summary?.state === "answering" || this.summary?.state === "waiting";
    this.entries = fromTimeline(this.timeline, this.modes);
    if (!answering) this.interruptAnswers();
    this.waitingForAnswer = answering || this.unanswered !== undefined;
    // An open request must be in sight, however long the answer is after it.
    const open = this.entries.some(
      (entry) => entry.kind === "agent" && entry.items.some((item) => isOpen(item)),
    );
    if (this.summary?.state === "waiting" && !open && page.before !== null) {
      this.askForPage(page.before);
      return;
    }
    this.opening = false;
    if (this.unanswered !== undefined) this.entries.push({ kind: "user", text: this.unanswered });
  }

  /** Input follows the state of the chat, also when another device wrote in it (`UI-22`). */
  private summaryChanged(summary: SessionSummary): void {
    const before = this.summary;
    this.summary = summary;
    const answering = summary.state === "answering" || summary.state === "waiting";
    const wasAnswering = before?.state === "answering" || before?.state === "waiting";
    let read = summary.mode_id !== before?.mode_id;
    if (answering && !wasAnswering) {
      // The text came from another device, or the service may have put a note before it.
      read ||= this.unanswered === undefined || this.mayGetNote;
      this.mayGetNote = false;
      if (!this.waitingForAnswer) this.answerModeId = summary.mode_id;
      this.unanswered = undefined;
      this.waitingForAnswer = true;
    } else if (!answering && this.unanswered === undefined) {
      // Over without a word to this client, such as when it failed for another one.
      this.interruptAnswers();
      this.waitingForAnswer = false;
    }
    this.modeChanged(summary.mode_id);
    if (read && !this.opening) this.askForPage();
  }

  /** What has not ended will not: the answer is marked and its requests are closed (`UI-9`). */
  private interruptAnswers(): void {
    for (const entry of this.entries) {
      if (entry.kind === "agent" && !entry.complete) {
        entry.interrupted = true;
        closeRequests(entry);
      }
    }
  }

  /** Asks for the question from its first page on. */
  private ask(problem?: string): void {
    this.question = { items: [], unchanged: 0, canTrust: false };
    if (problem !== undefined) this.question.problem = problem;
    this.get();
  }

  private get(cursor?: string): void {
    const message: FolderTrustGet = { type: "folder.trust.get" };
    if (cursor !== undefined) message.cursor = cursor;
    this.trustRequests.push("get");
    this.socket?.send(JSON.stringify(message));
  }

  private trustPage(page: FolderTrustPage): void {
    this.trustRequests.shift();
    // Asked anew meanwhile, or trusted: this page is of a question that is no longer shown.
    if (!this.question || this.trustRequests.length > 0) return;
    const first = this.question.adapter === undefined;
    if (!first && page.fingerprint !== this.fingerprint) {
      this.ask();
      return;
    }
    this.fingerprint = page.fingerprint;
    this.question = {
      ...this.question,
      adapter: page.adapter,
      folder: page.folder,
      items: [...this.question.items, ...page.items],
      unchanged: page.unchanged,
      canTrust: page.next_cursor === null,
    };
    if (page.next_cursor !== null) this.get(page.next_cursor);
  }

  private trustChanged(trusted: boolean): void {
    if (!trusted) {
      // The session of the agent ends with the trust; it may not remember the chat after that.
      this.mayGetNote = true;
      this.ask();
      return;
    }
    this.question = undefined;
    // An answer of this device that changed nothing gets no reply.
    this.trustRequests = this.trustRequests.filter((request) => request === "get");
  }

  private trustFailed(problem: string): void {
    const request = this.trustRequests.shift();
    if (!this.question || this.trustRequests.length > 0) return;
    // What was shown is out of date, so it is read anew; what cannot be read waits for the owner.
    if (request === "give") this.ask(problem);
    else this.question = { items: [], unchanged: 0, canTrust: false, problem };
  }

  /** The text that the service did not take goes back to the owner (`UI-26`, `UI-34`). */
  private takeBackText(): boolean {
    const last = this.entries.at(-1);
    if (this.unanswered === undefined || last?.kind !== "user") return false;
    this.entries.pop();
    this.returned = { id: (this.returned?.id ?? 0) + 1, text: last.text };
    this.unanswered = undefined;
    this.waitingForAnswer = false;
    return true;
  }

  private modeChanged(modeId: string | undefined): void {
    if (modeId === undefined) return;
    this.modeId = modeId;
    if (this.chosenModeId === modeId) {
      this.answerModeId = modeId;
      this.chosenModeId = undefined;
    }
    if (this.modeRequest?.id !== modeId) return;
    const { refused } = this.modeRequest;
    this.modeRequest = undefined;
    // The service did change the mode, so the error that came before was about the answer.
    if (refused) this.answerFailed();
  }

  /** The answer failed (`MSG-9`): nothing can answer its requests any more. */
  private answerFailed(): void {
    if (this.waitingForAnswer) {
      for (const entry of this.entries) {
        if (entry.kind === "agent" && !entry.complete) closeRequests(entry);
      }
    }
    this.unanswered = undefined;
    this.waitingForAnswer = false;
  }

  /** The answer with this id, created on its first event. */
  private agentEntry(id: string): AgentEntry {
    return agentEntryIn(this.entries, id);
  }

  /** The end of an answer, by `agent.message.end` or `agent.message.stopped`, closes its requests. */
  private finish(entry: AgentEntry): void {
    entry.complete = true;
    closeRequests(entry);
    this.waitingForAnswer = false;
    this.chosenModeId = undefined;
    if (this.modeRequest?.refused) this.modeRequest = undefined;
  }

  /** A tool call starts, or a known one changes in place (`UI-14`). */
  private tool(message: AgentTool): void {
    const entry = this.agentEntry(message.message_id);
    const update = {
      toolKind: toolKind(message.kind),
      title: message.title,
      status: message.status,
    };
    const found = entry.items.find(
      (item): item is ToolCallItem => item.kind === "tool" && item.toolId === message.tool_id,
    );
    if (found) Object.assign(found, update);
    else entry.items.push({ kind: "tool", toolId: message.tool_id, ...update });
  }

  private requested(message: AgentApprovalRequest): void {
    // A request id is unique in its session; a repeated one is not shown twice.
    if (this.request(message.request_id)) return;
    const item: RequestItem = {
      kind: "request",
      requestId: message.request_id,
      toolKind: toolKind(message.kind),
      title: message.title,
      details: message.details,
      options: message.options.map((option) => ({ ...option })),
      state: "open",
    };
    if (message.tool_id !== undefined) item.toolId = message.tool_id;
    this.agentEntry(message.message_id).items.push(item);
  }

  /** The request with this id in any answer. */
  private request(id: string): RequestItem | undefined {
    for (const entry of this.entries) {
      if (entry.kind !== "agent") continue;
      for (const item of entry.items) {
        if (item.kind === "request" && item.requestId === id) return item;
      }
    }
    return undefined;
  }

  private changed(): void {
    const conversation = this.conversation;
    for (const listener of this.listeners) listener(conversation);
  }
}

function agentEntryIn(entries: ConversationEntry[], id: string): AgentEntry {
  const found = entries.find((entry) => entry.kind === "agent" && entry.id === id);
  if (found?.kind === "agent") return found;
  const created: AgentEntry = { kind: "agent", id, text: "", items: [], complete: false };
  entries.push(created);
  return created;
}

/** The entries of a timeline as the conversation shows live ones (`UI-22`, `UI-24`, `UI-33`). */
function fromTimeline(
  timeline: readonly TimelineEntry[],
  modes: readonly Mode[],
): ConversationEntry[] {
  const entries: ConversationEntry[] = [];
  for (const part of timeline) {
    switch (part.entry) {
      case "user":
        entries.push({ kind: "user", text: part.text });
        break;
      case "agent": {
        const answer = agentEntryIn(entries, part.message_id);
        // A long answer comes in parts, each with the same end.
        answer.text += part.text;
        answer.complete = part.end === "end" || part.end === "stopped";
        if (part.end === "stopped") answer.stopped = true;
        if (part.end === "failed" || part.end === "interrupted") answer.interrupted = true;
        break;
      }
      case "tool":
        agentEntryIn(entries, part.message_id).items.push({
          kind: "tool",
          toolId: part.tool_id,
          toolKind: toolKind(part.kind),
          title: part.title,
          status: part.status,
        });
        break;
      case "approval": {
        const chosen = part.options.find((option) => option.id === part.outcome);
        const item: RequestItem = {
          kind: "request",
          requestId: part.request_id,
          toolKind: toolKind(part.kind),
          title: part.title,
          details: part.details,
          options: part.options,
          state: part.outcome === null ? "open" : chosen ? "chosen" : "closed",
        };
        if (part.tool_id !== undefined) item.toolId = part.tool_id;
        if (chosen) item.chosenOptionId = chosen.id;
        agentEntryIn(entries, part.message_id).items.push(item);
        break;
      }
      case "note":
        entries.push({ kind: "notice", text: NOTES[part.note] });
        break;
      case "mode": {
        const label = modes.find((mode) => mode.id === part.mode_id)?.label ?? part.mode_id;
        const how = {
          owner: `, set from ${part.device}.`,
          agent: ", as the owner chose in the request above.",
          reset: ": free modes were reset when a device was unpaired.",
        }[part.by];
        entries.push({ kind: "notice", text: `Mode: ${label}${how}` });
        break;
      }
    }
  }
  return entries;
}

function isOpen(item: AnswerItem): boolean {
  return item.kind === "request" && item.state === "open";
}

/** Closes the open requests of an answer: their buttons no longer work (`UI-13`). */
function closeRequests(entry: AgentEntry): void {
  for (const item of entry.items) {
    if (item.kind === "request" && item.state === "open") item.state = "closed";
  }
}

/** A copy of an entry that later changes of the conversation do not reach. */
function copy(entry: ConversationEntry): ConversationEntry {
  if (entry.kind !== "agent") return { ...entry };
  return { ...entry, items: entry.items.map((item) => ({ ...item })) };
}
