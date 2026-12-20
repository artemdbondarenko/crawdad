import {
  isFree,
  parseAnswer,
  type AnswerItem,
  type ApprovalOption,
  type Conversation,
  type ConversationEntry,
  type Mode,
} from "@crawdad/shared";
import { CUT_LINE, detailsPieces, sizeLine, sizeOf, titlePieces, withoutCut } from "../details";
import { answerNodes } from "../markdown";
import { mark, pieceNodes } from "./marks";
import type { ButtonGuard } from "./guard";
import { confirmElement, propertiesElement } from "./mode-parts";
import { EndOfScroll, scrollerOf } from "./scroll";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/** UI-19: the label each entry starts with; it comes from the kind of the entry, never from its text. */
const KIND_LABELS: Record<ConversationEntry["kind"], string> = {
  user: "You",
  agent: "Agent",
  notice: "Notice",
  error: "Error",
};

/** What the requests of an answer need besides themselves: the modes, and how an option is chosen. */
interface Choices {
  readonly modes: readonly Mode[];
  /** The option whose free mode the owner is asked to confirm (`UI-31`). */
  readonly confirming: { requestId: string; optionId: string } | undefined;
  choose(requestId: string, option: ApprovalOption): void;
  confirm(requestId: string, optionId: string): void;
  cancel(): void;
  /** Guards the button of an action, which stays the same while the answer is drawn again (`UI-39`). */
  hold(button: HTMLButtonElement, action: string): void;
  /** The text of an answer or of the owner as nodes of the page; called once per entry, in order. */
  text(entry: RenderedEntry): Node[];
}

type RenderedEntry = Extract<ConversationEntry, { kind: "agent" | "user" }>;

/** The nodes of a rendered text, built for that text and the version of the dialect. */
interface Rendered {
  readonly text: string;
  readonly version: string | undefined;
  readonly nodes: Node[];
}

/** `conversation`: the entries with their tool calls and requests (`UI-3`, `UI-12`–`UI-14`, `UI-19`). */
export class ConversationWidget extends Widget {
  private readonly list = this.ownerDocument.createElement("ol");
  /** Above the first entry while the timeline goes on there; in sight, it brings the page before (`UI-25`). */
  private readonly older = this.ownerDocument.createElement("button");
  private olderInSight: IntersectionObserver | undefined;
  private visit: number | undefined;
  /** The owner went to another chat, and nothing of it has been shown yet. */
  private arriving = false;
  /** The first entry that is shown, to tell when others come above it. */
  private first: string | undefined;
  private readonly end = new EndOfScroll();
  /** Tells when the room of the conversation changes, such as when the message field grows. */
  private room: ResizeObserver | undefined;
  private watched: Element | undefined;
  /** How many entries are shown, and which of their requests are open. */
  private shown = 0;
  private open: ReadonlySet<string> = new Set();
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  private confirming: Choices["confirming"];
  /**
   * The rendered texts shown: answers by their id, the owner's texts by the text and how many equal ones came
   * before it, so that equal texts do not share nodes. Only a text that changed is parsed again.
   */
  private rendered = new Map<string, Rendered>();

  protected build({ connection, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    this.list.dataset["role"] = "messages";
    this.older.type = "button";
    this.older.hidden = true;
    this.older.dataset["role"] = "older";
    this.older.textContent = "Earlier messages";
    this.older.addEventListener("click", () => connection.loadOlder());
    const view = this.ownerDocument.defaultView;
    if (view && "IntersectionObserver" in view) {
      this.olderInSight = new view.IntersectionObserver((seen) => {
        if (seen.some((entry) => entry.isIntersecting)) connection.loadOlder();
      });
    }
    if (view && "ResizeObserver" in view) {
      this.room = new view.ResizeObserver(() => this.keepEnd());
    }
    this.append(this.older, this.list);
  }

  protected override show(conversation: Conversation): void {
    if (this.visit !== undefined && this.visit !== conversation.visit) {
      this.arriving = true;
      this.first = undefined;
      this.shown = 0;
      this.open = new Set();
      this.rendered = new Map();
    }
    this.visit = conversation.visit;

    const first = firstKey(conversation.entries);
    const above = this.first !== undefined && first !== undefined && first !== this.first;
    this.first = first;
    const { entries } = conversation;
    const open = openRequests(entries);
    const waiting = [...open].some((id) => this.open.has(id));
    const sent = !above && entries.length > this.shown && entries.at(-1)?.kind === "user";
    this.open = open;
    this.shown = entries.length;

    const scroller = scrollerOf(this);
    if (scroller !== this.watched) {
      this.room?.disconnect();
      this.room?.observe(scroller);
      this.watched = scroller;
    }
    const below = scroller.scrollHeight - scroller.scrollTop;
    let kept = this.end.isKept(scroller);
    this.draw(conversation);
    if (this.arriving && entries.length > 0) {
      this.arriving = false;
      this.arrive(scroller);
      kept = this.end.isKept(scroller) && open.size === 0;
    } else if (above) {
      // UI-25: what came above moves nothing the owner sees.
      scroller.scrollTop = scroller.scrollHeight - below;
    } else if ((kept || sent) && !waiting) {
      // UI-38: the buttons of a request the owner is reading stay where they are.
      scroller.scrollTop = scroller.scrollHeight;
      kept = true;
    }
    this.end.remember(scroller, kept);

    const hidden = conversation.hasOlder === undefined;
    if (hidden !== this.older.hidden || above) {
      this.older.hidden = hidden;
      // Observed anew, it is told again that it is in sight, as when a short page came.
      this.olderInSight?.unobserve(this.older);
      if (!hidden) this.olderInSight?.observe(this.older);
    }
  }

  /** UI-38: less room for the conversation does not put its end out of sight, unless a request is open. */
  private keepEnd(): void {
    const scroller = this.watched;
    if (!scroller || this.open.size > 0 || !this.end.isKept(scroller)) return;
    scroller.scrollTop = scroller.scrollHeight;
    this.end.remember(scroller, true);
  }

  /** UI-22: shows an open request from its beginning, since its buttons come after all of it, or else the end. */
  private arrive(scroller: Element): void {
    const request = this.list.querySelector('[data-role="request"][data-state="open"]');
    if (request) {
      request.scrollIntoView({ block: "start" });
    } else {
      scroller.scrollTop = scroller.scrollHeight;
    }
  }

  private draw(conversation: Conversation): void {
    const connection = this.connection;
    if (!connection) return;
    const doc = this.ownerDocument;
    const choices = this.choices(
      connection,
      conversation.mode?.modes ?? [],
      conversation.markdownVersion,
    );
    this.list.replaceChildren(
      ...conversation.entries.map((entry) => entryElement(doc, entry, choices)),
    );
    this.list.hidden = PAIRING_STATES.has(conversation.state);
  }

  /** A text as elements of the dialect, or as text when it is not rendered (`MD-20`, `UI-11`). */
  private renderedText(key: string, text: string, version: string | undefined): Node[] {
    const known = this.rendered.get(key);
    if (known?.text === text && known.version === version) return known.nodes;
    const blocks = parseAnswer(text, version);
    const doc = this.ownerDocument;
    const nodes = blocks ? answerNodes(doc, blocks) : [doc.createTextNode(text)];
    this.rendered.set(key, { text, version, nodes });
    return nodes;
  }

  private choices(
    connection: ChatConnection,
    modes: readonly Mode[],
    version: string | undefined,
  ): Choices {
    const ask = (confirming: Choices["confirming"]): void => {
      this.confirming = confirming;
      this.draw(connection.conversation);
    };
    const repeats = new Map<string, number>();
    const keyOf = (entry: RenderedEntry): string => {
      if (entry.kind === "agent") return `agent ${entry.id}`;
      const before = repeats.get(entry.text) ?? 0;
      repeats.set(entry.text, before + 1);
      return `user ${before} ${entry.text}`;
    };
    const confirm = (requestId: string, optionId: string): void => {
      this.confirming = undefined;
      connection.answer(requestId, optionId);
    };
    return {
      modes,
      confirming: this.confirming,
      choose: (requestId, option) => {
        if (option.mode_id === undefined) return confirm(requestId, option.id);
        const mode = modes.find(({ id }) => id === option.mode_id);
        if (mode && !isFree(mode)) return confirm(requestId, option.id);
        // A mode the client was not told of cannot be explained, so it is never sent.
        if (mode) ask({ requestId, optionId: option.id });
      },
      confirm,
      cancel: () => ask(undefined),
      // Another chat may have a request with the same id.
      hold: (button, action) => this.guard?.hold(button, `request ${this.visit} ${action}`),
      text: (entry) => this.renderedText(keyOf(entry), entry.text, version),
    };
  }
}

/** The ids of the requests that wait for the owner. */
function openRequests(entries: readonly ConversationEntry[]): ReadonlySet<string> {
  const ids = new Set<string>();
  for (const entry of entries) {
    if (entry.kind !== "agent") continue;
    for (const part of entry.items) {
      if (part.kind === "request" && part.state === "open") ids.add(part.requestId);
    }
  }
  return ids;
}

/** Tells the first entry from others; it stays the same while an answer grows. */
function firstKey(entries: readonly ConversationEntry[]): string | undefined {
  const [first] = entries;
  if (!first) return undefined;
  return first.kind === "agent" ? `agent ${first.id}` : `${first.kind} ${first.text}`;
}

/**
 * One line of the conversation, starting with the label of its kind (`UI-19`). An answer shows its tool
 * calls and requests first (`UI-12`, `UI-14`), then its text, rendered by the dialect of the connection, as
 * the owner's text is; notices, errors and everything else the agent sent are text nodes, never markup (`UI-11`).
 */
function entryElement(doc: Document, entry: ConversationEntry, choices: Choices): HTMLLIElement {
  const item = doc.createElement("li");
  item.dataset["kind"] = entry.kind;
  item.append(mark(doc, "kind-label", KIND_LABELS[entry.kind]));
  if (entry.kind === "user") {
    item.append(...choices.text(entry));
    return item;
  }
  if (entry.kind !== "agent") {
    item.append(entry.text);
    return item;
  }
  item.append(
    ...entry.items.map((part) => answerItemElement(doc, part, choices)),
    ...choices.text(entry),
  );
  if (entry.interrupted) {
    // Cut off by a lost connection: marked, and no longer shown as still arriving (UI-9).
    item.dataset["interrupted"] = "";
    item.append(" ", mark(doc, "interrupted", "Interrupted"));
  } else if (entry.stopped) {
    // UI-15: the owner stopped it.
    item.dataset["stopped"] = "";
    item.append(" ", mark(doc, "stopped", "Stopped"));
  } else if (!entry.complete) {
    item.dataset["pending"] = "";
  }
  return item;
}

/**
 * A tool call is one line, "title — status" (`UI-14`). A request shows the size of its details, its
 * title, all of its details with runs and direction characters as marks, then one button per option
 * (`UI-12`); allowing buttons and declining ones differ by `data-option-kind`. Once the request is answered or
 * closed, all its buttons are disabled and the chosen one is marked (`UI-13`).
 */
function answerItemElement(doc: Document, part: AnswerItem, choices: Choices): HTMLElement {
  if (part.kind === "tool") {
    const line = doc.createElement("div");
    line.dataset["role"] = "tool";
    line.dataset["toolKind"] = part.toolKind;
    line.dataset["status"] = part.status;
    line.textContent = `${part.title} — ${part.status}`;
    return line;
  }
  const box = doc.createElement("section");
  box.dataset["role"] = "request";
  box.dataset["state"] = part.state;
  box.dataset["toolKind"] = part.toolKind;

  const { shown, cut } = withoutCut(part.details);
  const size = doc.createElement("p");
  size.dataset["role"] = "request-size";
  if (cut) size.dataset["cut"] = "";
  size.textContent = sizeLine(sizeOf(shown), cut);
  box.append(size);

  const title = doc.createElement("p");
  title.dataset["role"] = "request-title";
  title.append(...pieceNodes(doc, titlePieces(part.title)));
  box.append(title);

  if (part.details !== "") {
    const details = doc.createElement("pre");
    details.dataset["role"] = "request-details";
    details.append(...pieceNodes(doc, detailsPieces(shown)));
    if (cut) details.append(mark(doc, "cut", CUT_LINE));
    box.append(details);
  }

  const options = doc.createElement("div");
  options.dataset["role"] = "request-options";
  for (const option of part.options) {
    const choice = doc.createElement("button");
    choice.type = "button";
    choice.dataset["option"] = option.id;
    choice.dataset["optionKind"] = option.kind;
    choice.textContent = option.label;
    choice.disabled = part.state !== "open";
    if (part.chosenOptionId === option.id) {
      choice.dataset["chosen"] = "";
      choice.setAttribute("aria-pressed", "true");
    }
    choices.hold(choice, `${part.requestId} ${option.id}`);
    choice.addEventListener("click", () => choices.choose(part.requestId, option));
    options.append(choice);
    const mode = choices.modes.find(({ id }) => id === option.mode_id);
    if (mode) {
      // UI-31: what the option changes besides answering the request.
      const changes = doc.createElement("div");
      changes.dataset["role"] = "option-mode";
      changes.append(`Mode: ${mode.label}`, propertiesElement(doc, mode));
      options.append(changes);
      const { confirming } = choices;
      const asked = confirming?.requestId === part.requestId && confirming.optionId === option.id;
      if (asked && part.state === "open") {
        options.append(
          confirmElement(
            doc,
            mode,
            `Switch to ${mode.label}`,
            () => choices.confirm(part.requestId, option.id),
            () => choices.cancel(),
            (yes) => choices.hold(yes, `${part.requestId} ${option.id} confirmed`),
          ),
        );
      }
    }
  }
  box.append(options);
  return box;
}
