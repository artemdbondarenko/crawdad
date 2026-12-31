import { ChangesRegistry } from "./changes";
import { ChatRegistry, type CompareTitles } from "./chats";
import { isTooLong, type PictureOutcome, type PictureOutcomes } from "./markdown";
import { pictureMarks } from "./picture-marks";
import { sendPicture, type MessagePicture, type PictureFailure } from "./pictures";
import { randomId } from "./random-id";
import type {
  AgentApprovalRequest,
  AgentPicture,
  AgentTool,
  ApprovalAnswer,
  ApprovalOption,
  CrawdadProtocolMessage as ProtocolMessage,
  Error as ProtocolError,
  ErrorCode,
  FolderTrustGet,
  FolderTrustGive,
  FolderTrustPage,
  Mode,
  NoteEntry,
  PairingAnswer,
  PairingClosed,
  Picture,
  PictureProblem,
  ServiceReady,
  SessionArchiveSet,
  SessionClose,
  SessionDelete,
  SessionDeleted,
  SessionHistory,
  SessionHistoryPage,
  SessionList,
  SessionModeSet,
  SessionOpen,
  SessionOpened,
  SessionPinSet,
  SessionRename,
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
  /** The order of the titles of chats in the language of the page. */
  compareTitles?: CompareTitles;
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

/** A picture that the adapter reported, or why it is not shown: it has no place in the text (`PIC-28`). */
export type PictureItem = { kind: "picture" } & (
  { picture: ShownPicture; problem?: undefined } | { problem: PictureProblem; picture?: undefined }
);

/** What an answer holds besides its text, in the order it arrived. */
export type AnswerItem = (ToolCallItem | RequestItem | PictureItem | ModeNotice) & {
  /** Position in the answer text at first appearance. Absent before any text. */
  offset?: number;
};

/**
 * One line of the conversation. An answer holds its tool calls and requests in `items` (`UI-12`,
 * `UI-14`). An answer that was cut off or failed is `interrupted` and never grows again (`UI-9`,
 * `UI-24`); one that was stopped is `stopped` (`UI-15`). A `notice` is a note of the service or a change
 * of the mode (`UI-24`, `UI-33`).
 */
export type ConversationEntry =
  | {
      kind: "user";
      text: string;
      pictures?: readonly ShownPicture[];
      /** The agent did not get the pictures (`PIC-20`). */
      unseen?: true;
    }
  | {
      kind: "agent";
      id: string;
      text: string;
      items: AnswerItem[];
      /** What the service said of the images of the text; of the same one it may have said it twice. */
      pictures?: PlacedOutcome[];
      complete: boolean;
      interrupted?: true;
      stopped?: true;
      /** `text` may begin in the middle: the pages with its beginning are asked for and not here yet (`UI-50`). */
      beginningMissing?: true;
    }
  /** What the service answered. */
  | { kind: "error"; error: ServiceError }
  /** What the client found itself. */
  | { kind: "error"; problem: ClientProblem }
  | { kind: "notice"; notice: NoteEntry["note"] | "elsewhere" | "deleted" }
  | ModeNotice;

/** What the service said of an image, and which one it is. */
export interface PlacedOutcome extends PictureOutcome {
  readonly place: number;
  /** The text segment that `place` is counted in: how many items come before it. Without it, the whole answer. */
  readonly segment?: number;
}

/** A picture of a message of the owner or of an answer: where it is on the service, and its size (`PIC-7`). */
export interface ShownPicture {
  /** Absent while the message is on its way: the chat has the picture once the service has taken the message. */
  address?: string;
  width: number;
  height: number;
}

/** An `error` of the service (`MSG-10`): the page has its own text for a code it knows (`LANG-12`). */
export interface ServiceError {
  /** Absent, or not one of the protocol of this page, when the service is of another version. */
  code?: ErrorCode;
  /** What is too long, for `configuration_item_too_long`. */
  itemKind?: TrustItem["kind"];
  /** In English, or in the words of the adapter for `adapter_message`. */
  message: string;
}

/**
 * What went wrong without an answer of the service: the connection went before the first text of a new chat was
 * answered, or a message could not be read.
 */
export type ClientProblem =
  | "first_text_lost"
  | "unreadable_message"
  /** A picture was not taken, so nothing was sent (`PIC-8`). */
  | `picture_${PictureFailure}`
  /** The connection went while the pictures were being sent. */
  | "pictures_interrupted"
  /** The chat could not take the message any more once its pictures were sent. */
  | "pictures_too_late"
  /** The connection went before the answer, and the message is not in the timeline. */
  | "message_lost";

/** A change of the mode, by its label, and who made it (`UI-33`). */
export type ModeNotice =
  | { kind: "notice"; notice: "mode_owner"; mode: string; device: string }
  | { kind: "notice"; notice: "mode_agent" | "mode_reset"; mode: string };

type AgentEntry = Extract<ConversationEntry, { kind: "agent" }>;

function addItem(answer: AgentEntry, item: AnswerItem): void {
  if (answer.text.length) item.offset = answer.text.length;
  answer.items.push(item);
}

type Segment = { kind: "text"; text: string; intermediate: boolean; pictures?: PictureOutcomes };

/** Text deltas are contiguous until the first appearance of another item (UI-3). */
export function answerParts(answer: AgentEntry): (AnswerItem | Segment)[] {
  const parts: (AnswerItem | Segment)[] = [];
  let start = 0;
  let images = 0;
  let last: Segment | undefined;
  const action = answer.items.findLastIndex(({ kind }) => kind === "tool" || kind === "request");
  const segment = (index: number, end: number, intermediate: boolean) => {
    const text = answer.text.slice(start, end);
    const pictures = answer.pictures && outcomesOf(answer.pictures, index, images);
    if (pictures) images += pictureMarks(text).length;
    start = end;
    if (!text.trim()) return;
    last = { kind: "text", text, intermediate, ...(pictures && { pictures }) };
    parts.push(last);
  };
  answer.items.forEach((item, index) => {
    segment(index, item.offset ?? 0, index <= action);
    parts.push(item);
  });
  segment(answer.items.length, answer.text.length, false);
  if (last && (answer.complete || answer.interrupted)) last.intermediate = false;
  return parts;
}

/** What was said of the images of the segment `index`, after `before` images of the answer. */
function outcomesOf(
  placed: readonly PlacedOutcome[],
  index: number,
  before: number,
): PictureOutcomes {
  const outcomes: Record<number, PictureOutcome> = {};
  for (const { place, segment, ...outcome } of placed) {
    if (segment === undefined) outcomes[place - before] = outcome;
    else if (segment === index) outcomes[place] = outcome;
  }
  return outcomes;
}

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
  problem?: ServiceError;
}

function serviceError({ code, item_kind: itemKind, message }: ProtocolError): ServiceError {
  return { code, ...(itemKind && { itemKind }), message };
}

/** A request to confirm a new device (`UI-52`, `UI-53`). Name, `User-Agent` and check come from that device. */
export interface PairingRequestView {
  requestId: string;
  name: string;
  /** Where the service saw the new device come from. */
  address: string;
  userAgent: string | null;
  check: string;
  /** When the time left runs out, as `Date.now()` counts. */
  endsAt: number;
  /** `answered` once this client sent its answer; `closed` once the wait is over. */
  state: "open" | "answered" | "closed";
  /** How the wait ended, once closed; `refused` when the service did not take the answer of this client. */
  outcome?: PairingClosed["outcome"] | "refused";
  /** The device that confirmed or declined. */
  device?: string;
}

/** That a device was paired (`UI-54`); `id` tells two notices apart. */
export interface PairingNoticeView {
  id: number;
  name: string;
  address: string;
  at: string;
}

/** Everything a client shows; a new object on every change. */
export interface Conversation {
  state: ConnectionState;
  /**
   * Another number whenever the owner goes to another chat or asks for a new one: what was typed is not for it
   * (`UI-18`). It stays when an empty chat gets its id.
   */
  visit: number;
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
  returned?: { id: number; text: string; pictures?: readonly MessagePicture[] };
  /** The pictures of a message are being sent (`PIC-6`); what is in the field stays there until the message is sent. */
  sendingPictures?: true;
  /** The chat that was shown was deleted, and this empty one is in its place: what was typed stays (`UI-65`). */
  afterDeleted?: true;
  /** The timeline goes on above the first entry; `loadOlder()` brings the next page (`UI-25`). */
  hasOlder?: true;
  /** The entries begin with the first one of the chat, which is not an empty one (`UI-67`). */
  fromStart?: true;
  /** The version of the Markdown of answers, as the last `service.ready` said; absent before it (`MD-19`). */
  markdownVersion?: string;
  /** The last request to confirm a new device this connection got, whichever chat is shown. */
  pairingRequest?: PairingRequestView;
  /** The last notice that a device was paired. */
  pairingNotice?: PairingNoticeView;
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

/** Codes that are always about a change of a chat in the list, so they are said there (`UI-64`). */
const LIST_CODES: ReadonlySet<ErrorCode> = new Set<ErrorCode>([
  "chat_not_saved",
  "chat_archived",
  "subchat_not_pinned",
  "chat_busy",
  "chat_changed",
  "agent_record_busy",
  "agent_delete_failed",
  "agent_delete_unknown",
  "chat_not_deleted",
]);

/** A message of this client that the service has not taken yet. */
interface SentMessage {
  text: string;
  pictures: readonly MessagePicture[];
  /** The ids the pictures were sent with, in the same order. */
  ids: readonly string[];
}

/** What the client knows of the chat it shows. */
class ChatView {
  /** Undefined while the chat is empty (`UI-23`). */
  sessionId: string | undefined;
  /** The id the first text of the empty chat was sent with, until the service names the chat. */
  draftId: string | undefined;
  /** The last summary of the chat that came. */
  summary: SessionSummary | undefined;
  /** The chat is asked for, and the service has not said that it is open: what comes of it is of an earlier visit. */
  unconfirmed = false;
  /** The chat is opened, and its timeline has not come yet (`UI-5`, `UI-22`). */
  opening = false;
  /** The pages of the timeline asked for and not here yet; `older` ones go above the others. */
  pagesAsked: Array<"last" | "older"> = [];
  timeline: readonly TimelineEntry[] = [];
  /** A page of the timeline has come, or the chat began here: `before` tells whether there is more of it. */
  hasTimeline = false;
  /** The cursor of the page before `timeline`; null when there is none. */
  before: string | null = null;
  entries: ConversationEntry[] = [];
  waitingForAnswer = false;
  /** A message of this client that no answer has started for yet. */
  unanswered: SentMessage | undefined;
  /** Stops the sending of pictures that is under way. */
  sending: AbortController | undefined;
  /**
   * What the connection took with it: a message with pictures, which is in the timeline or comes back to the owner
   * (`PIC-8`), or the sending of pictures.
   */
  lost: SentMessage | "sending" | undefined;
  /** The service may put a note before the next answer, as after the chat was opened again. */
  mayGetNote = false;
  modeId: string | undefined;
  /** The mode of the answer under way. */
  answerModeId: string | undefined;
  /** The mode of the option the owner chose in a request: the answer goes on in it (`SES-33`). */
  chosenModeId: string | undefined;
  /** A change of the mode the service has not confirmed; `refused` once an `error` came instead. */
  modeRequest: { id: string; refused: boolean; code?: ErrorCode | undefined } | undefined;
  returned: Conversation["returned"];
  /** It is in the place of a chat that was deleted. */
  afterDeleted = false;
}

/**
 * The client side of the conversation with the service. `start()` checks the device key with
 * `GET /device`, then opens the WebSocket; after a close it checks and reconnects with growing pauses
 * and shows the chat again from its timeline (`UI-5`). Joins the parts of each answer by `message_id`
 * and tells subscribers about every change.
 *
 * It shows one chat at a time and has only that one open: an empty one, which is the client's alone
 * (`UI-23`), until the first text gets it an id, or one of the list (`UI-22`). The service sends what the clients are not told as it happens — texts from other devices, notes,
 * changes of the mode — only in pages of the timeline, so the last page is read anew when there may be some.
 */
export class ServiceConnection {
  private readonly url: string;
  private readonly openSocket: SocketFactory;
  private readonly fetchDevice: DeviceFetch;
  private readonly timers: Timers;
  private readonly listeners = new Set<(conversation: Conversation) => void>();
  private socket: Socket | undefined;
  /** The list of chats (`UI-20`, `UI-21`). */
  readonly chats: ChatRegistry;
  /** The changes in the working folder (`VIEW-1`–`VIEW-9`). */
  readonly changes = new ChangesRegistry((message) => this.socket?.send(JSON.stringify(message)));
  /** The chat that is shown; another object for another chat, so that nothing of one is left in the other. */
  private chat = new ChatView();
  private visit = 0;
  private drafts = 0;
  /** First texts of chats the owner left before the service had named them. */
  private readonly leftDrafts = new Set<string>();
  /** Every `session.open` the service has not answered, in order, with the view that waits for it. */
  private opens: Array<{ sessionId: string; view: ChatView }> = [];
  /** The chats this device has asked to delete and has no answer about yet. */
  private readonly deletions = new Set<string>();
  private returnedTexts = 0;
  private state: ConnectionState = "connecting";
  /** What `service.ready` said (`MSG-3`). */
  private agentCanStop = false;
  private markdownVersion: string | undefined;
  private modes: readonly Mode[] = [];
  private newChatModeId: string | undefined;
  /** What the owner is asked while the folder is not trusted. */
  private question: TrustQuestion | undefined;
  private fingerprint: string | undefined;
  /** The messages about trust the service has not answered yet; it answers them in order. */
  private trustRequests: Array<"get" | "give"> = [];
  private running = false;
  /** Bumped on every stop, so a device check or a socket of an earlier run is ignored. */
  private run = 0;
  private retry: unknown;
  private pauseMs = FIRST_PAUSE_MS;

  constructor(page: PageLocation, dependencies: ConnectionDependencies = {}) {
    this.url = serviceUrl(page);
    this.chats = new ChatRegistry(dependencies.compareTitles);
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

  private pairingRequest: PairingRequestView | undefined;
  private pairingNotice: PairingNoticeView | undefined;

  get conversation(): Conversation {
    const conversation: Conversation = {
      state: this.state,
      visit: this.visit,
      entries: this.chat.entries.map(copy),
      // A text carries the mode the owner sees, so it waits until a change of it is confirmed (`SES-30`).
      canSend:
        this.state === "connected" &&
        !this.chat.opening &&
        !this.chat.waitingForAnswer &&
        !this.chat.sending &&
        !this.changingMode &&
        this.question === undefined,
      canStop: this.state === "connected" && this.chat.waitingForAnswer && this.agentCanStop,
    };
    const partial = this.partialAnswer(conversation.entries);
    if (partial) partial.beginningMissing = true;
    if (this.question) {
      conversation.trust = {
        ...this.question,
        canTrust: this.question.canTrust && this.state === "connected",
      };
    }
    if (this.chat.returned) conversation.returned = this.chat.returned;
    if (this.chat.sending) conversation.sendingPictures = true;
    if (this.chat.afterDeleted) conversation.afterDeleted = true;
    if (this.markdownVersion !== undefined) conversation.markdownVersion = this.markdownVersion;
    if (this.pairingRequest) conversation.pairingRequest = { ...this.pairingRequest };
    if (this.pairingNotice) conversation.pairingNotice = { ...this.pairingNotice };
    if (this.state === "connected" && !this.chat.opening && this.chat.before !== null) {
      conversation.hasOlder = true;
    }
    const empty = this.chat.sessionId === undefined;
    if (this.chat.hasTimeline && this.chat.before === null) conversation.fromStart = true;
    const current = this.mode(empty ? this.newChatModeId : this.chat.modeId);
    if (current) {
      conversation.mode = {
        modes: this.modes,
        current,
        newChat: this.mode(this.newChatModeId) ?? current,
      };
      if (empty) conversation.mode.empty = true;
      const answering = this.chat.waitingForAnswer ? this.mode(this.chat.answerModeId) : undefined;
      if (answering && answering !== current) conversation.mode.answering = answering;
    }
    return conversation;
  }

  /**
   * Shows a chat of the list (`UI-22`) and leaves the one that was shown, which goes on in the service. False, and
   * nothing changed, when it is shown already, not in the list, or there is no connection.
   */
  openChat(sessionId: string): boolean {
    const summary = this.chats.find(sessionId);
    if (this.state !== "connected" || !summary || sessionId === this.chat.sessionId) return false;
    this.chats.forgetOutcome();
    this.leaveChat();
    this.chat.sessionId = sessionId;
    this.chat.summary = summary;
    this.chat.modeId = summary.mode_id;
    this.chat.answerModeId = summary.mode_id;
    this.openAgain(sessionId);
    this.changed();
    return true;
  }

  /**
   * Asks the service to rename a chat of the list (`UI-61`), which need not be shown; the list has the new title
   * once the service confirms. False, and nothing sent, for an empty title or without a connection.
   */
  renameChat(sessionId: string, title: string): boolean {
    // A pasted text may hold what a name must not (SES-37).
    const trimmed = title.replace(/[\p{Cc}\u2028\u2029]/gu, " ").trim();
    if (trimmed === "") return false;
    const message: SessionRename = {
      type: "session.rename",
      session_id: sessionId,
      title: trimmed,
    };
    return this.changeChat(message);
  }

  /** Asks the service to pin a chat of the list or to unpin it (`UI-60`), as with `renameChat`. */
  pinChat(sessionId: string, pinned: boolean): boolean {
    const message: SessionPinSet = { type: "session.pin.set", session_id: sessionId, pinned };
    return this.changeChat(message);
  }

  /** Asks the service to put a chat into the archive or to take it out (`UI-60`), as with `renameChat`. */
  archiveChat(sessionId: string, archived: boolean): boolean {
    const message: SessionArchiveSet = {
      type: "session.archive.set",
      session_id: sessionId,
      archived,
    };
    return this.changeChat(message);
  }

  /**
   * Asks the service to delete a chat, as with `renameChat`; the owner has confirmed it (`UI-63`). `chat` is what the
   * question was asked for: the service deletes nothing when a turn has started since.
   */
  deleteChat(chat: SessionSummary): boolean {
    const message: SessionDelete = {
      type: "session.delete",
      session_id: chat.session_id,
      state: chat.state,
      last_turn_at: chat.last_turn_at,
    };
    if (!this.changeChat(message)) return false;
    this.deletions.add(chat.session_id);
    return true;
  }

  private changeChat(
    message: SessionRename | SessionPinSet | SessionArchiveSet | SessionDelete,
  ): boolean {
    if (this.state !== "connected") return false;
    this.chats.forgetOutcome();
    this.socket?.send(JSON.stringify(message));
    return true;
  }

  /**
   * Shows an empty chat (`UI-16`, `UI-23`). It stops nothing. False when the one that is shown is empty already: it
   * stays, as a new visit.
   */
  newChat(): boolean {
    const other = this.chat.sessionId !== undefined || this.chat.entries.length > 0;
    if (other) this.leaveChat();
    else {
      this.stopSending();
      this.visit++;
    }
    this.changed();
    return other;
  }

  private leaveChat(): void {
    this.stopSending();
    const { sessionId, draftId } = this.chat;
    if (sessionId !== undefined && this.state === "connected") this.closeChat(sessionId);
    if (draftId !== undefined) this.leftDrafts.add(draftId);
    this.chat = new ChatView();
    this.visit++;
  }

  private closeChat(sessionId: string): void {
    const message: SessionClose = { type: "session.close", session_id: sessionId };
    this.socket?.send(JSON.stringify(message));
  }

  /** Asks for the page before what is shown (`UI-25`); false when there is none, or one is on its way. */
  loadOlder(): boolean {
    if (!this.conversation.hasOlder || this.chat.pagesAsked.length > 0) return false;
    this.askForPage(this.chat.before ?? undefined);
    return true;
  }

  private mode(id: string | undefined): Mode | undefined {
    return this.modes.find((mode) => mode.id === id);
  }

  private get changingMode(): boolean {
    return this.chat.modeRequest !== undefined && !this.chat.modeRequest.refused;
  }

  /** Calls `listener` on every change; returns the function that stops it. */
  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Sends `text` to the agent; false, and nothing sent, when the conversation cannot take it now. */
  send(text: string): boolean {
    return this.sendMessage({ text, pictures: [], ids: [] });
  }

  /**
   * Sends the pictures one after another, then the message with them (`PIC-6`). False when the message was not sent:
   * the conversation says why, unless the owner has gone to another chat. Nothing is taken from the owner before.
   */
  async sendWithPictures(text: string, pictures: readonly MessagePicture[]): Promise<boolean> {
    if (!this.conversation.canSend) return false;
    const { chat } = this;
    const sending = new AbortController();
    chat.sending = sending;
    this.changed();
    const ids: string[] = [];
    let failure: PictureFailure | undefined;
    for (const { blob } of pictures) {
      const id = randomId();
      failure = await sendPicture(id, blob, this.fetchDevice, sending.signal);
      if (chat.sending !== sending) return false;
      if (failure) break;
      ids.push(id);
    }
    chat.sending = undefined;
    if (failure) chat.entries.push({ kind: "error", problem: `picture_${failure}` });
    else if (this.sendMessage({ text, pictures, ids })) return true;
    // The question about the folder says by itself why nothing can be sent.
    else if (!this.question) chat.entries.push({ kind: "error", problem: "pictures_too_late" });
    this.changed();
    return false;
  }

  /** The pictures that are not sent yet stay with the owner. */
  private stopSending(): boolean {
    const { sending } = this.chat;
    this.chat.sending = undefined;
    sending?.abort();
    return sending !== undefined;
  }

  private sendMessage(sent: SentMessage): boolean {
    if (!this.conversation.canSend) return false;
    const { text, ids } = sent;
    const { sessionId } = this.chat;
    const modeId = sessionId === undefined ? this.newChatModeId : this.chat.modeId;
    if (modeId === undefined) return false;
    let message: UserMessage;
    if (sessionId === undefined) {
      // The first text of an empty chat (`UI-23`).
      this.chat.draftId = `draft-${++this.drafts}`;
      this.chat.modeId = modeId;
      message = { type: "user.message", draft_id: this.chat.draftId, text, mode_id: modeId };
    } else {
      message = { type: "user.message", session_id: sessionId, text, mode_id: modeId };
    }
    const [first, ...others] = ids;
    if (first !== undefined) message.pictures = [first, ...others];
    this.chat.answerModeId = modeId;
    this.socket?.send(JSON.stringify(message));
    this.chat.entries.push(sentEntry(sent));
    this.chat.unanswered = sent;
    this.chat.waitingForAnswer = true;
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
    if (
      request?.state !== "open" ||
      this.chat.sessionId === undefined ||
      this.state !== "connected"
    ) {
      return false;
    }
    const option = request.options.find((item) => item.id === optionId);
    if (!option) return false;
    this.chat.chosenModeId = option.mode_id;
    const message: ApprovalAnswer = {
      type: "approval.answer",
      session_id: this.chat.sessionId,
      request_id: requestId,
      option_id: optionId,
    };
    this.socket?.send(JSON.stringify(message));
    request.state = "chosen";
    request.chosenOptionId = optionId;
    this.changed();
    return true;
  }

  /**
   * Confirms or declines the new device of the open request `requestId` (`UI-53`); the request is then
   * `answered`. False, and nothing sent, when that request is not open or the connection is not.
   */
  answerPairing(requestId: string, confirm: boolean): boolean {
    const request = this.pairingRequest;
    if (
      request?.requestId !== requestId ||
      request.state !== "open" ||
      this.state !== "connected"
    ) {
      return false;
    }
    const message: PairingAnswer = { type: "pairing.answer", request_id: requestId, confirm };
    this.socket?.send(JSON.stringify(message));
    request.state = "answered";
    this.changed();
    return true;
  }

  /** Sends `turn.stop` (`UI-15`); false, and nothing sent, when **Stop** is not shown. */
  stop(): boolean {
    if (!this.conversation.canStop || this.chat.sessionId === undefined) return false;
    const message: TurnStop = { type: "turn.stop", session_id: this.chat.sessionId };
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
    if (this.chat.sessionId === undefined || this.state !== "connected" || this.changingMode) {
      return false;
    }
    if (modeId === this.chat.modeId || !this.mode(modeId)?.available) return false;
    const message: SessionModeSet = {
      type: "session.mode.set",
      session_id: this.chat.sessionId,
      mode_id: modeId,
    };
    this.chat.modeRequest = { id: modeId, refused: false };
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
    // Its wait is not told to the next connection (MSG-22); one that is over stays to be read.
    if (this.pairingRequest && this.pairingRequest.state !== "closed")
      this.pairingRequest = undefined;
    const withPictures = this.chat.unanswered?.pictures.length ? this.chat.unanswered : undefined;
    const interrupted = this.stopSending();
    if (this.chat.draftId !== undefined) {
      // No chat to look the message up in.
      if (withPictures) this.takeBackText();
      this.chat.entries.push({ kind: "error", problem: "first_text_lost" });
      this.chat.draftId = undefined;
    } else if (this.chat.sessionId === undefined) {
      if (interrupted) this.chat.entries.push({ kind: "error", problem: "pictures_interrupted" });
    } else if (interrupted || withPictures) {
      this.chat.lost = withPictures ?? "sending";
    }
    this.changes.lost();
    this.leftDrafts.clear();
    this.deletions.clear();
    this.opens = [];
    this.chat.unanswered = undefined;
    this.chat.opening = false;
    this.chat.pagesAsked = [];
    this.chat.waitingForAnswer = false;
    this.agentCanStop = false;
    this.chat.modeRequest = undefined;
    this.chat.chosenModeId = undefined;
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
      this.chat.entries.push({ kind: "error", problem: "unreadable_message" });
      this.changed();
      return;
    }
    if (message.type.startsWith("agent.") && "session_id" in message) {
      if (!this.ofShownChat(message)) return;
    }
    switch (message.type) {
      case "service.ready":
        this.ready(message);
        break;
      case "session.list.page": {
        const next = this.chats.page(message);
        if (next !== undefined) this.askForList(next);
        return;
      }
      case "changes.changed":
        this.changes.told(message);
        return;
      case "changes.page":
        this.changes.page(message);
        return;
      case "changes.file.page":
        this.changes.filePage(message);
        return;
      case "session.opened":
        if (!this.opened(message)) return;
        break;
      case "session.history.page":
        if (!this.ofShownChat(message)) return;
        this.historyPage(message);
        break;
      case "user.pictures.unseen":
        if (!this.ofShownChat(message)) return;
        this.picturesUnseen();
        break;
      case "session.changed":
        this.chats.update(message.summary);
        if (!this.ofShownChat(message.summary)) return;
        this.summaryChanged(message.summary);
        break;
      case "session.deleted":
        if (!this.deleted(message)) return;
        break;
      case "session.busy":
        if (message.session_id !== this.chat.sessionId) return;
        this.takeBackText();
        this.chat.entries.push({ kind: "notice", notice: "elsewhere" });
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
        this.messageTaken();
        this.chat.waitingForAnswer = true;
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
      case "agent.picture":
        this.picture(message);
        break;
      case "agent.approval.request":
        this.requested(message);
        break;
      case "agent.approval.closed": {
        const request = this.request(message.request_id);
        if (request?.state === "open") request.state = "closed";
        break;
      }
      case "pairing.request":
        this.pairingRequest = {
          requestId: message.request_id,
          name: message.name,
          address: message.address,
          userAgent: message.user_agent,
          check: message.check,
          endsAt: Date.now() + message.expires_in * 1000,
          state: "open",
        };
        break;
      case "pairing.closed": {
        const request = this.pairingRequest;
        if (request?.requestId !== message.request_id) return;
        request.state = "closed";
        request.outcome = message.outcome;
        if (message.device !== undefined) request.device = message.device;
        break;
      }
      case "pairing.notice":
        this.pairingNotice = {
          id: (this.pairingNotice?.id ?? 0) + 1,
          name: message.name,
          address: message.address,
          at: message.at,
        };
        break;
      case "error": {
        if (message.session_id !== undefined && this.isOfList(message.session_id, message.code)) {
          // It ends no answer and refuses no text, also in the chat that is shown.
          // Nor does it end a deletion when it says that one is under way.
          if (message.code !== "chat_deleting") this.deletions.delete(message.session_id);
          this.chats.failed(message.session_id, serviceError(message));
          return;
        }
        const ofNoChat = message.session_id === undefined && message.draft_id === undefined;
        if (ofNoChat && this.changes.failed(message.code)) return;
        if (
          ofNoChat &&
          message.code === "pairing_request_closed" &&
          this.pairingRequest?.state === "answered"
        ) {
          this.pairingRequest.state = "closed";
          this.pairingRequest.outcome = "refused";
          break;
        }
        if (ofNoChat && this.trustRequests.length > 0) {
          this.trustFailed(serviceError(message));
          break;
        }
        if (message.draft_id !== undefined) {
          if (message.draft_id !== this.chat.draftId) return;
          // There is no chat: it stays empty, and the next text starts one anew.
          this.chat.draftId = undefined;
        }
        if (message.draft_id !== undefined) this.leftDrafts.delete(message.draft_id);
        if (message.session_id !== undefined) {
          if (message.session_id !== this.chat.sessionId) return;
          if (message.code === "unknown_chat" && this.chat.unconfirmed) {
            // Deleted while there was no connection, or before the list told of it.
            this.chats.remove(message.session_id);
            this.leaveDeleted(message.session_id);
            break;
          }
          if (message.code === "chat_deleting") this.takeBackText();
          if (this.chat.opening) {
            // Without its timeline the chat stays as it was shown; one the service does not have is left.
            if (this.chat.unconfirmed) {
              this.chat.sessionId = undefined;
              this.opens = this.opens.filter((open) => open.sessionId !== message.session_id);
            }
            this.chat.unconfirmed = false;
            this.chat.opening = false;
            this.chat.pagesAsked = [];
            this.findLost();
          }
        }
        if (!ofNoChat && this.question && this.takeBackText()) break;
        this.chat.entries.push({ kind: "error", error: serviceError(message) });
        // Not about the chat, such as a refused setting: an answer or a change of its mode goes on.
        if (ofNoChat) break;
        if (this.chat.modeRequest && !this.chat.modeRequest.refused && this.chat.waitingForAnswer) {
          // Taken as the answer to the change of the mode; modeChanged() tells when it was not.
          this.chat.modeRequest.refused = true;
          this.chat.modeRequest.code = message.code;
          break;
        }
        this.chat.modeRequest = undefined;
        this.answerFailed(message.code);
        break;
      }
      default:
        // Only clients send the others, or this client has no use for them yet.
        return;
    }
    this.changed();
  }

  /** Whether an error is said at the list and not in the conversation. */
  private isOfList(sessionId: string, code: ErrorCode): boolean {
    // This one also refuses a text and a change of the mode, which are of the conversation.
    if (code !== "chat_deleting") return LIST_CODES.has(code);
    const { chat } = this;
    return (
      sessionId !== chat.sessionId ||
      (chat.unanswered === undefined && chat.modeRequest === undefined)
    );
  }

  /** A chat is deleted, by this device or another (`UI-65`); false when it is not the one that is shown. */
  private deleted({ session_id: id, agent_record_left: left }: SessionDeleted): boolean {
    this.chats.remove(id, this.deletions.delete(id) && left);
    if (id !== this.chat.sessionId) {
      this.opens = this.opens.filter((open) => open.sessionId !== id);
      return false;
    }
    this.leaveDeleted(id);
    return true;
  }

  /** An empty chat takes the place of the one that is shown and is not there any more. */
  private leaveDeleted(sessionId: string): void {
    this.opens = this.opens.filter((open) => open.sessionId !== sessionId);
    this.stopSending();
    this.takeBackText();
    const { returned } = this.chat;
    this.chat = new ChatView();
    this.chat.returned = returned;
    this.chat.afterDeleted = true;
    this.chat.entries.push({ kind: "notice", notice: "deleted" });
    this.visit++;
  }

  private ready(message: ServiceReady): void {
    this.state = "connected";
    this.pauseMs = FIRST_PAUSE_MS;
    this.agentCanStop = message.can_stop;
    this.markdownVersion = message.markdown_version;
    this.modes = message.modes;
    this.newChatModeId = message.new_chat_mode;
    this.question = undefined;
    if (!message.folder_trusted) this.ask();
    this.changes.connected();
    this.chats.read();
    this.askForList();
    if (this.chat.sessionId !== undefined) this.openAgain(this.chat.sessionId);
  }

  private askForList(cursor?: string): void {
    const message: SessionList = { type: "session.list" };
    if (cursor !== undefined) message.cursor = cursor;
    this.socket?.send(JSON.stringify(message));
  }

  /** Whether the message is of the chat that is shown, and of this visit to it. */
  private ofShownChat(message: { session_id?: string }): boolean {
    return message.session_id === this.chat.sessionId && !this.chat.unconfirmed;
  }

  /** A chat is open for this connection: one the client asked for, or a new one; false when it is not shown. */
  private opened(message: SessionOpened): boolean {
    this.chats.update(message.summary);
    if (message.draft_id !== undefined) {
      if (message.draft_id !== this.chat.draftId) {
        // The owner went on to another chat before the service had named this one.
        if (this.leftDrafts.delete(message.draft_id)) this.closeChat(message.session_id);
        return false;
      }
      this.chat.draftId = undefined;
      this.chat.sessionId = message.session_id;
      this.chat.hasTimeline = true;
    } else {
      const index = this.opens.findIndex((open) => open.sessionId === message.session_id);
      const [open] = index < 0 ? [] : this.opens.splice(index, 1);
      if (open?.view !== this.chat) return false;
      this.chat.unconfirmed = false;
      this.chat.modeId = message.summary.mode_id;
    }
    this.chat.summary = message.summary;
    return true;
  }

  /** The chat is shown from its timeline once the last page of it is here (`UI-5`). */
  private openAgain(sessionId: string): void {
    const message: SessionOpen = { type: "session.open", session_id: sessionId };
    this.socket?.send(JSON.stringify(message));
    this.opens.push({ sessionId, view: this.chat });
    this.chat.unconfirmed = true;
    this.chat.opening = true;
    this.chat.mayGetNote = true;
    this.askForPage();
  }

  /** Asks for the last page of the timeline, or the one before `before`. */
  private askForPage(before?: string): void {
    if (this.chat.sessionId === undefined) return;
    const message: SessionHistory = { type: "session.history", session_id: this.chat.sessionId };
    if (before !== undefined) message.before = before;
    this.chat.pagesAsked.push(before === undefined ? "last" : "older");
    this.socket?.send(JSON.stringify(message));
  }

  private historyPage(page: SessionHistoryPage): void {
    const asked = this.chat.pagesAsked.shift();
    // Another last page is on its way: it has what came meanwhile.
    if (this.chat.pagesAsked.includes("last")) return;
    if (asked === "older") {
      this.chat.timeline = [...page.entries, ...this.chat.timeline];
      this.chat.before = page.before;
    } else {
      this.lastPage(page);
      this.chat.hasTimeline = true;
    }
    const answering =
      this.chat.summary?.state === "answering" || this.chat.summary?.state === "waiting";
    // Older pages must not replace the live deltas and choices received since the last snapshot.
    this.chat.entries =
      asked === "older"
        ? fromTimeline(page.session_id, page.entries, this.modes, this.chat.entries)
        : fromTimeline(page.session_id, this.chat.timeline, this.modes);
    const partial = this.partialAnswer(this.chat.entries);
    if (!answering) this.interruptAnswers(partial);
    this.chat.waitingForAnswer = answering || this.chat.unanswered !== undefined;
    // An open request must be in sight, however long the answer is after it.
    const open = this.chat.entries.some(
      (entry) => entry.kind === "agent" && entry.items.some((item) => isOpen(item)),
    );
    if (this.chat.summary?.state === "waiting" && !open && page.before !== null) {
      this.askForPage(page.before);
      return;
    }
    if (this.lostIsAbove()) {
      this.askForPage(this.chat.before ?? undefined);
      return;
    }
    this.chat.opening = false;
    if (asked !== "older" && this.chat.unanswered !== undefined)
      this.chat.entries.push(sentEntry(this.chat.unanswered));
    this.findLost();
    if (partial) this.askForPage(this.chat.before ?? undefined);
  }

  /** Whether the message the connection took with it may be in a page that is not here: its answer may be long. */
  private lostIsAbove(): boolean {
    const { lost, before, timeline } = this.chat;
    if (typeof lost !== "object" || before === null) return false;
    return !timeline.some(({ entry }) => entry === "user");
  }

  /** Tells the owner what became of what the connection took with it, and gives it back when the chat does not have it. */
  private findLost(): void {
    const { lost, timeline } = this.chat;
    if (lost === undefined) return;
    if (lost === "sending") {
      this.chat.entries.push({ kind: "error", problem: "pictures_interrupted" });
    } else if (!timeline.some((entry) => entry.entry === "user" && holds(entry, lost))) {
      this.giveBack(lost);
      this.chat.entries.push({ kind: "error", problem: "message_lost" });
    }
    this.chat.lost = undefined;
  }

  /** Leading mode changes may belong to an answer that started on the previous page (UI-50). */
  private partialAnswer(entries: readonly ConversationEntry[]): AgentEntry | undefined {
    if (this.chat.before === null) return undefined;
    const first = entries.find((entry) => !("mode" in entry));
    return first?.kind === "agent" && !isTooLong(first.text) ? first : undefined;
  }

  /** Puts the last page, read anew, under the older entries that are shown already; without a gap only. */
  private lastPage(page: SessionHistoryPage): void {
    const first = page.entries[0];
    // Equal phrases and pictures can occur even in a single answer. Only a unique boundary is safe.
    const key = first && first.entry !== "agent" && first.entry !== "picture" && entryKey(first);
    const index = key ? this.chat.timeline.findIndex((entry) => entryKey(entry) === key) : -1;
    const repeated =
      index > 0 && this.chat.timeline.findLastIndex((entry) => entryKey(entry) === key) !== index;
    if (page.before !== null && index > 0 && !repeated) {
      this.chat.timeline = [...this.chat.timeline.slice(0, index), ...page.entries];
      return;
    }
    this.chat.timeline = page.entries;
    this.chat.before = page.before;
  }

  /** Input follows the state of the chat, also when another device wrote in it (`UI-22`). */
  private summaryChanged(summary: SessionSummary): void {
    const before = this.chat.summary;
    this.chat.summary = summary;
    const answering = summary.state === "answering" || summary.state === "waiting";
    const wasAnswering = before?.state === "answering" || before?.state === "waiting";
    let read = summary.mode_id !== before?.mode_id;
    if (before?.state === "waiting" && summary.state !== "waiting" && this.closeAnswered()) {
      // The timeline says which option the other device chose.
      read = true;
    }
    if (answering && !wasAnswering) {
      // The text came from another device, or the service may have put a note before it.
      read ||= this.chat.unanswered === undefined || this.chat.mayGetNote;
      this.chat.mayGetNote = false;
      if (!this.chat.waitingForAnswer) this.chat.answerModeId = summary.mode_id;
      this.messageTaken();
      this.chat.waitingForAnswer = true;
    } else if (!answering && this.chat.unanswered === undefined) {
      // Over without a word to this client, such as when it failed for another one.
      this.interruptAnswers();
      this.chat.waitingForAnswer = false;
    }
    this.modeChanged(summary.mode_id);
    if (read && !this.chat.opening) this.askForPage();
  }

  /** The chat waits for nobody any more: what is open here was answered elsewhere (`UI-13`); whether there was any. */
  private closeAnswered(): boolean {
    const answered = this.chat.entries.filter(
      (entry) => entry.kind === "agent" && entry.items.some((item) => isOpen(item)),
    );
    for (const entry of answered) if (entry.kind === "agent") closeRequests(entry);
    return answered.length > 0;
  }

  /** What has not ended will not: the answer is marked and its requests are closed (`UI-9`). */
  private interruptAnswers(partial?: AgentEntry): void {
    for (const entry of this.chat.entries) {
      if (entry === partial) continue;
      if (entry.kind === "agent" && !entry.complete) {
        entry.interrupted = true;
        closeRequests(entry);
      }
    }
  }

  /** Asks for the question from its first page on. */
  private ask(problem?: ServiceError): void {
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
      this.chat.mayGetNote = true;
      this.ask();
      return;
    }
    this.question = undefined;
    // An answer of this device that changed nothing gets no reply.
    this.trustRequests = this.trustRequests.filter((request) => request === "get");
  }

  private trustFailed(problem: ServiceError): void {
    const request = this.trustRequests.shift();
    if (!this.question || this.trustRequests.length > 0) return;
    // What was shown is out of date, so it is read anew; what cannot be read waits for the owner.
    if (request === "give") this.ask(problem);
    else this.question = { items: [], unchanged: 0, canTrust: false, problem };
  }

  /** The agent does not get the pictures of the last message of the owner (`PIC-20`). */
  private picturesUnseen(): void {
    const at = this.chat.entries.findLastIndex(({ kind }) => kind === "user");
    const last = this.chat.entries[at];
    if (last?.kind === "user" && last.pictures) this.chat.entries[at] = { ...last, unseen: true };
  }

  /** The text that the service did not take goes back to the owner (`UI-26`, `UI-34`). */
  private takeBackText(): boolean {
    const { unanswered, lost } = this.chat;
    // It is not known what became of it, and there is no timeline any more to see.
    if (unanswered === undefined && typeof lost === "object") this.giveBack(lost);
    const at = this.chat.entries.findLastIndex(({ kind }) => kind === "user");
    if (unanswered === undefined || at < 0) return false;
    this.chat.entries.splice(at, 1);
    this.giveBack(unanswered);
    this.chat.unanswered = undefined;
    this.chat.waitingForAnswer = false;
    return true;
  }

  private giveBack({ text, pictures }: SentMessage): void {
    this.chat.returned = { id: ++this.returnedTexts, text };
    if (pictures.length > 0) this.chat.returned.pictures = pictures;
  }

  /** The service has put the message into the chat, so its pictures are there too (`PIC-13`). */
  private messageTaken(): void {
    const { unanswered, sessionId, entries } = this.chat;
    this.chat.unanswered = undefined;
    if (!unanswered || unanswered.ids.length === 0 || sessionId === undefined) return;
    const at = entries.findLastIndex(({ kind }) => kind === "user");
    const last = entries[at];
    if (last?.kind !== "user" || !last.pictures) return;
    const pictures = last.pictures.map((picture, index) => ({
      ...picture,
      address: addressOf(sessionId, unanswered.ids[index] ?? ""),
    }));
    entries[at] = { ...last, pictures };
  }

  private modeChanged(modeId: string): void {
    this.chat.modeId = modeId;
    if (this.chat.chosenModeId === modeId) {
      this.chat.answerModeId = modeId;
      this.chat.chosenModeId = undefined;
    }
    if (this.chat.modeRequest?.id !== modeId) return;
    const { refused, code } = this.chat.modeRequest;
    this.chat.modeRequest = undefined;
    // The service did change the mode, so the error that came before was about the answer.
    if (refused) this.answerFailed(code);
  }

  /** The answer failed (`MSG-9`): nothing can answer its requests any more. */
  private answerFailed(code: ErrorCode | undefined): void {
    // The agent has not got it, so the owner does not have to paste the pictures again (`PIC-8`).
    if (this.chat.unanswered?.pictures.length && code !== "agent_failed") this.takeBackText();
    if (this.chat.waitingForAnswer) {
      for (const entry of this.chat.entries) {
        if (entry.kind === "agent" && !entry.complete) closeRequests(entry);
      }
    }
    this.chat.unanswered = undefined;
    this.chat.waitingForAnswer = false;
  }

  /** The answer with this id, created on its first event. */
  private agentEntry(id: string): AgentEntry {
    return agentEntryIn(this.chat.entries, id);
  }

  /** The end of an answer, by `agent.message.end` or `agent.message.stopped`, closes its requests. */
  private finish(entry: AgentEntry): void {
    entry.complete = true;
    closeRequests(entry);
    this.chat.waitingForAnswer = false;
    this.chat.chosenModeId = undefined;
    if (this.chat.modeRequest?.refused) this.chat.modeRequest = undefined;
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
    else addItem(entry, { kind: "tool", toolId: message.tool_id, ...update });
  }

  /** What became of an image of the text, or a picture that stands on its own (`PIC-27`). */
  private picture(message: AgentPicture): void {
    const { session_id: sessionId, place, source } = message;
    const entry = this.agentEntry(message.message_id);
    if (place !== undefined && source !== undefined) {
      (entry.pictures ??= []).push({ place, ...outcomeOf(sessionId, { ...message, source }) });
    } else {
      addPicture(entry, sessionId, message);
    }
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
    addItem(this.agentEntry(message.message_id), item);
  }

  /** The request with this id in any answer. */
  private request(id: string): RequestItem | undefined {
    for (const entry of this.chat.entries) {
      if (entry.kind !== "agent") continue;
      for (const item of entry.items) {
        if (item.kind === "request" && item.requestId === id) return item;
      }
    }
    return undefined;
  }

  private changed(): void {
    this.chats.show(this.chat.sessionId);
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

function addressOf(sessionId: string, id: string): string {
  return `/pictures/${sessionId}/${id}`;
}

function shownPicture(sessionId: string, { id, width, height }: Picture): ShownPicture {
  return { address: addressOf(sessionId, id), width, height };
}

/** The part of a message or an entry that says what became of a picture. */
interface Said {
  picture?: Picture;
  problem?: PictureProblem;
  shown?: true;
}

function outcomeOf(
  sessionId: string,
  { source, picture, problem, shown }: Said & { source: string },
): PictureOutcome {
  return {
    source,
    ...(picture && { picture: shownPicture(sessionId, picture) }),
    ...(problem && { problem }),
    ...(shown && { shown }),
  };
}

function addPicture(answer: AgentEntry, sessionId: string, { picture, problem }: Said): void {
  if (picture) addItem(answer, { kind: "picture", picture: shownPicture(sessionId, picture) });
  else if (problem) addItem(answer, { kind: "picture", problem });
}

/** Whether the entry is of this message; its pictures tell, whose ids nobody else has. */
function holds({ pictures }: Extract<TimelineEntry, { entry: "user" }>, { ids }: SentMessage) {
  return pictures?.some(({ id }) => id === ids[0]) ?? false;
}

/** The entry of a message that is on its way to the service. */
function sentEntry({ text, pictures }: SentMessage): ConversationEntry {
  if (pictures.length === 0) return { kind: "user", text };
  return { kind: "user", text, pictures: pictures.map(({ width, height }) => ({ width, height })) };
}

function ownerEntry(
  sessionId: string,
  { text, pictures, unseen }: Extract<TimelineEntry, { entry: "user" }>,
): ConversationEntry {
  if (!pictures) return { kind: "user", text };
  const shown = pictures.map((picture) => shownPicture(sessionId, picture));
  return { kind: "user", text, pictures: shown, ...(unseen && { unseen }) };
}

/** The entries of a timeline as the conversation shows live ones (`UI-22`, `UI-24`, `UI-33`). */
function fromTimeline(
  sessionId: string,
  timeline: readonly TimelineEntry[],
  modes: readonly Mode[],
  following: ConversationEntry[] = [],
): ConversationEntry[] {
  const entries: ConversationEntry[] = [];
  // A mode has no message id. Keep it inside the answer when the same answer continues.
  function answerFor(id: string): AgentEntry {
    const index = entries.findLastIndex((entry) => !("mode" in entry));
    const previous = entries[index];
    if (previous?.kind === "agent" && previous.id === id) {
      for (const notice of entries.splice(index + 1))
        if ("mode" in notice) addItem(previous, notice);
      return previous;
    }
    return agentEntryIn(entries, id);
  }
  for (const part of timeline) {
    switch (part.entry) {
      case "user":
        entries.push(ownerEntry(sessionId, part));
        break;
      case "agent": {
        const answer = answerFor(part.message_id);
        // Only intervening events separate segments. A page break does not.
        const segment = answer.items.length;
        for (const image of part.pictures ?? [])
          (answer.pictures ??= []).push({
            place: image.place,
            segment,
            ...outcomeOf(sessionId, image),
          });
        answer.text += part.text;
        answer.complete = part.end === "end" || part.end === "stopped";
        if (part.end === "stopped") answer.stopped = true;
        if (part.end === "failed" || part.end === "interrupted") answer.interrupted = true;
        break;
      }
      case "picture":
        addPicture(answerFor(part.message_id), sessionId, part);
        break;
      case "tool":
        addItem(answerFor(part.message_id), {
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
        addItem(answerFor(part.message_id), item);
        break;
      }
      case "note":
        entries.push({ kind: "notice", notice: part.note });
        break;
      case "mode": {
        const mode = modes.find(({ id }) => id === part.mode_id)?.label ?? part.mode_id;
        entries.push(
          part.by === "owner"
            ? { kind: "notice", notice: "mode_owner", mode, device: part.device ?? "" }
            : { kind: "notice", notice: part.by === "agent" ? "mode_agent" : "mode_reset", mode },
        );
        break;
      }
    }
  }
  for (const entry of following) {
    if (entry.kind !== "agent") {
      entries.push(entry);
      continue;
    }
    const answer = answerFor(entry.id);
    const offset = answer.text.length;
    const items = answer.items;
    // While this page was in flight, a status update could have arrived before its original call.
    const earlierTools = new Map<string, ToolCallItem>();
    for (const item of items) {
      if (item.kind === "tool") earlierTools.set(item.toolId, item);
    }
    // Where each segment is now; the first one goes on with the last one of this page.
    const segments = [items.length];
    for (const item of entry.items) {
      if (item.kind === "tool") {
        const earlier = earlierTools.get(item.toolId);
        if (earlier) {
          earlier.status = item.status;
          earlier.title = item.title;
          earlier.toolKind = item.toolKind;
          segments.push(items.length);
          continue;
        }
      }
      items.push(offset ? { ...item, offset: offset + (item.offset ?? 0) } : item);
      segments.push(items.length);
    }
    const pictures = [
      ...(answer.pictures ?? []),
      ...(entry.pictures ?? []).map((image) =>
        image.segment === undefined
          ? image
          : { ...image, segment: segments[image.segment] ?? items.length },
      ),
    ];
    Object.assign(answer, entry, {
      text: answer.text + entry.text,
      items,
      ...(pictures.length > 0 && { pictures }),
      complete: answer.complete || entry.complete,
    });
  }
  const active = entries.findLast((entry) => entry.kind === "agent");
  if (active?.kind === "agent" && !active.complete && !active.interrupted) answerFor(active.id);
  return entries;
}

/** Tells an entry from every other of its chat, also once the answer it belongs to has ended. */
function entryKey(entry: TimelineEntry): string {
  switch (entry.entry) {
    case "agent":
      return JSON.stringify([entry.entry, entry.message_id, entry.text]);
    case "tool":
      return JSON.stringify([entry.entry, entry.message_id, entry.tool_id]);
    case "approval":
      return JSON.stringify([entry.entry, entry.request_id]);
    default:
      return JSON.stringify(entry);
  }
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
  return {
    ...entry,
    items: entry.items.map((item) => ({ ...item })),
    ...(entry.pictures && { pictures: [...entry.pictures] }),
  };
}
