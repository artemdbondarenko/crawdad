import type { ServiceError } from "./connection";
import type { SessionListPage, SessionSummary } from "./generated/protocol";
import type { Texts } from "./texts/index";

/** How the list of chats is sorted (`UI-21`): by the last turn or the creation, newest first, or by title. */
export type ChatSort = "last_turn" | "created" | "title";

/** What a client shows of the list of chats; a new object on every change. */
export interface ChatList {
  /**
   * Sorted, with the pinned chats above the others, and above those the chats that wait for the owner when
   * `waitingFirst` is on. The subchats of a chat stand right after it (`UI-69`), see `mainChatOf`.
   */
  chats: readonly SessionSummary[];
  /** The archived chats, sorted the same way; they are not among `chats` (`UI-62`). */
  archive: readonly SessionSummary[];
  sort: ChatSort;
  /** The switch **Waiting for me**. */
  waitingFirst: boolean;
  /** The chat that is shown; absent while it is an empty one (`UI-23`). */
  current?: string;
  /** The last change of a chat of the list that failed (`UI-64`); absent once the owner has gone on. */
  failure?: ChatFailure;
  /** The title of the chat this device had deleted last, when the agent keeps its record of it (`UI-64`). */
  recordLeft?: string;
}

/** Why a chat could not be changed. */
export interface ChatFailure {
  sessionId: string;
  /** Absent for a chat the list does not have. */
  title?: string;
  error: ServiceError;
}

/**
 * The chat of `chats` that `chat` stands under, which are those of the list or those of the archive (`UI-68`);
 * undefined for a chat that stands by itself.
 */
export function mainChatOf(
  chat: SessionSummary,
  chats: ReadonlyMap<string, SessionSummary>,
): SessionSummary | undefined {
  const main = chat.main_session_id === undefined ? undefined : chats.get(chat.main_session_id);
  return main?.main_session_id === undefined ? main : undefined;
}

/** The order of two titles: below zero when `a` comes first. */
export type CompareTitles = (a: string, b: string) => number;

/**
 * What a client shows as the title of a chat, and its language. The title is a text of the owner, whose language nobody
 * knows (`LANG-5`); a chat that began with pictures alone has none, and the client says so in its own (`SES-6`).
 */
export function chatTitle(texts: Texts, title: string): { words: string; lang: string } {
  return title === ""
    ? { words: texts.say("picture"), lang: texts.language }
    : { words: title, lang: "" };
}

/** The order of titles in the language of the page (`LANG-6`), as they are shown. */
export function titleOrder(texts: Texts): CompareTitles {
  return (a, b) => texts.compare(chatTitle(texts, a).words, chatTitle(texts, b).words);
}

const browserOrder: CompareTitles = new Intl.Collator(undefined, { numeric: true }).compare;

/**
 * The list of chats as the client sees it (`UI-20`, `UI-21`): every page of `session.list` and every
 * `session.changed` goes in, the sorted list comes out. The sorting and the switch are the client's alone.
 */
export class ChatRegistry {
  private readonly listeners = new Set<(list: ChatList) => void>();
  private readonly compare: Readonly<Record<ChatSort, Compare>>;
  private chats = new Map<string, SessionSummary>();
  /** The list that is being read anew; it takes the place of `chats` with its last page. */
  private reading: Map<string, SessionSummary> | undefined;
  /** The chats a `session.changed` or a `session.deleted` told of since the reading began: it is newer than any page. */
  private told = new Set<string>();
  private sort: ChatSort = "last_turn";
  private waitingFirst = true;
  private current: string | undefined;
  private failure: ChatFailure | undefined;
  private recordLeft: string | undefined;

  /** `titles` is the order of the language of the page (`LANG-6`); the browser's own by default. */
  constructor(titles: CompareTitles = browserOrder) {
    this.compare = {
      last_turn: byLastTurn,
      created: (a, b) => newestFirst(a.created_at, b.created_at),
      title: (a, b) => titles(a.title, b.title),
    };
  }

  get list(): ChatList {
    const all = [...this.chats.values()];
    const list: ChatList = {
      chats: this.sorted(all.filter((chat) => !chat.archived)),
      archive: this.sorted(all.filter((chat) => chat.archived)),
      sort: this.sort,
      waitingFirst: this.waitingFirst,
    };
    if (this.current !== undefined) list.current = this.current;
    if (this.failure) list.failure = this.failure;
    if (this.recordLeft !== undefined) list.recordLeft = this.recordLeft;
    return list;
  }

  /** These chats, each main chat with its subchats after it (`UI-69`). */
  private sorted(chats: readonly SessionSummary[]): SessionSummary[] {
    const compare = this.compare[this.sort];
    const order: Compare = (a, b) => compare(a, b) || byLastTurn(a, b) || byId(a, b);
    const known = new Map(chats.map((chat) => [chat.session_id, chat]));
    const groups = new Map<string, SessionSummary[]>();
    for (const chat of chats) {
      const id = (mainChatOf(chat, known) ?? chat).session_id;
      const group = groups.get(id);
      if (group) group.push(chat);
      else groups.set(id, [chat]);
    }
    return [...groups]
      .flatMap(([id, group]) => {
        const main = known.get(id);
        if (!main) return [];
        const latest = group.reduce((one, other) => (byLastTurn(one, other) <= 0 ? one : other));
        return {
          // Where the group stands: as its main chat would, had that the last turn of them all.
          place: { ...main, last_turn_at: latest.last_turn_at },
          waits: this.waitingFirst && group.some(({ state }) => state === "waiting"),
          chats: [main, ...group.filter((chat) => chat !== main).sort(order)],
        };
      })
      .sort(
        (a, b) =>
          Number(b.waits) - Number(a.waits) ||
          Number(b.place.pinned) - Number(a.place.pinned) ||
          order(a.place, b.place),
      )
      .flatMap((group) => group.chats);
  }

  /** Calls `listener` on every change; returns the function that stops it. */
  subscribe(listener: (list: ChatList) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  setSort(sort: ChatSort): void {
    if (sort === this.sort) return;
    this.sort = sort;
    this.changed();
  }

  setWaitingFirst(on: boolean): void {
    if (on === this.waitingFirst) return;
    this.waitingFirst = on;
    this.changed();
  }

  find(sessionId: string): SessionSummary | undefined {
    return this.chats.get(sessionId);
  }

  /** The main chat of a subchat, wherever each of them is; undefined for any other chat (`UI-67`). */
  mainOf(chat: SessionSummary): SessionSummary | undefined {
    return mainChatOf(chat, this.chats);
  }

  /** For the connection: the list is asked for from its first page; what is known stays until it is here. */
  read(): void {
    this.reading = new Map();
    this.told = new Set();
  }

  /** For the connection: a page of the list; returns the cursor of the next one to ask for, if any. */
  page(page: SessionListPage): string | undefined {
    if (!this.reading) return undefined;
    for (const summary of page.sessions) {
      if (this.told.has(summary.session_id)) continue;
      this.reading.set(summary.session_id, summary);
      this.chats.set(summary.session_id, summary);
    }
    if (page.next_cursor === null) {
      this.chats = this.reading;
      this.reading = undefined;
    }
    this.changed();
    return page.next_cursor ?? undefined;
  }

  /** For the connection: a chat was created or its summary changed. */
  update(summary: SessionSummary): void {
    this.chats.set(summary.session_id, summary);
    if (this.reading) {
      this.reading.set(summary.session_id, summary);
      this.told.add(summary.session_id);
    }
    this.changed();
  }

  /**
   * For the connection: the service does not have the chat any more, and a page that was on its way does not bring it
   * back (`UI-65`). `recordLeft` when the owner is to be told that the agent keeps its record of it.
   */
  remove(sessionId: string, recordLeft = false): void {
    const title = this.chats.get(sessionId)?.title;
    if (recordLeft && title !== undefined) this.recordLeft = title;
    this.chats.delete(sessionId);
    this.reading?.delete(sessionId);
    this.told.add(sessionId);
    this.changed();
  }

  /** For the connection: the chat that is shown now. */
  show(sessionId: string | undefined): void {
    if (sessionId === this.current) return;
    this.current = sessionId;
    this.changed();
  }

  /** For the connection: a change of the chat failed. */
  failed(sessionId: string, error: ServiceError): void {
    const title = this.chats.get(sessionId)?.title;
    this.failure = title === undefined ? { sessionId, error } : { sessionId, title, error };
    this.changed();
  }

  /** For the connection: the owner has gone on, so what became of the last change is no longer said. */
  forgetOutcome(): void {
    if (!this.failure && this.recordLeft === undefined) return;
    this.failure = undefined;
    this.recordLeft = undefined;
    this.changed();
  }

  private changed(): void {
    if (this.listeners.size === 0) return;
    const list = this.list;
    for (const listener of this.listeners) listener(list);
  }
}

type Compare = (a: SessionSummary, b: SessionSummary) => number;

const byLastTurn: Compare = (a, b) => newestFirst(a.last_turn_at, b.last_turn_at);

/** Only so that two chats alike in everything else do not change places. */
const byId: Compare = (a, b) => (a.session_id < b.session_id ? -1 : 1);

function newestFirst(a: string, b: string): number {
  const [left, right] = [sortable(a), sortable(b)];
  return left === right ? 0 : left > right ? -1 : 1;
}

/** A UTC time of the protocol with nine digits of a second: the service leaves out those it does not need. */
function sortable(time: string): string {
  const [seconds = "", fraction = ""] = time.replace("Z", "").split(".");
  return `${seconds}.${fraction.padEnd(9, "0")}`;
}
