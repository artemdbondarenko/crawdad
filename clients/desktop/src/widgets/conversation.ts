import {
  answerParts,
  isFree,
  isTooLong,
  parseAnswer,
  type AnswerItem,
  type ApprovalOption,
  type Conversation,
  type ConversationEntry,
  type Mode,
  type PictureItem,
  type PictureOutcomes,
  type ShownPicture,
  type Texts,
  type ToolCallItem,
  type ToolKind,
} from "@crawdad/shared";
import { detailsPieces, sizeLine, sizeOf, withoutCut } from "../details";
import { browserTools, type CodeTools, type TextEnd } from "../code-block";
import { ShownBlocks } from "../markdown";
import { align, place, same, setText } from "../place";
import { errorWords } from "./error-words";
import { pictureOf } from "./icons";
import { MainChatButton } from "./main-chat";
import { mark, nameNodes, phraseNodes, pieceNodes } from "./marks";
import type { ButtonGuard } from "./guard";
import { confirmElement, propertiesElement } from "./mode-parts";
import {
  PictureWindow,
  TextPictures,
  pictureButton,
  pictureProblem,
  picturesElement,
} from "./picture-view";
import { PinnedQuestion, questionIndex } from "./pinned-question";
import { EndOfScroll, scrollerOf } from "./scroll";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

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
}

/** On the line of a subchat whose agent does not know the main chat (`STYLE-4`). */
const WITHOUT_FORK = "data-without-fork";

/** `conversation`: the entries with their tool calls and requests (`UI-3`, `UI-12`–`UI-14`, `UI-19`). */
export class ConversationWidget extends Widget {
  private readonly list = this.ownerDocument.createElement("ol");
  /** Above the first entry while the timeline goes on there; in sight, it brings the page before (`UI-25`). */
  private readonly older = this.ownerDocument.createElement("button");
  /** What a subchat begins with, above the first entry (`UI-67`). */
  private readonly subchatLine = this.ownerDocument.createElement("p");
  private mainChat: MainChatButton | undefined;
  private olderInSight: IntersectionObserver | undefined;
  private visit: number | undefined;
  /** The owner went to another chat, and nothing of it has been shown yet. */
  private arriving = false;
  /** The first entry that is shown, to tell when others come above it. */
  private first: string | undefined;
  /** Use the snapshot that produced the list, without copying the chat on each scroll. */
  private displayed: Conversation | undefined;
  private pin: PinnedQuestion | undefined;
  private pictures: PictureWindow | undefined;
  private scrollTarget: EventTarget | undefined;
  private readonly end = new EndOfScroll();
  /** The owner was at the end when the conversation was last in sight. */
  private atEnd = false;
  /** Tells when the room of the conversation changes, such as when the message field grows. */
  private room: ResizeObserver | undefined;
  private watched: Element | undefined;
  /** How many entries are shown, and which of their requests are open. */
  private shown = 0;
  private open: ReadonlySet<string> = new Set();
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  private confirming: Choices["confirming"];
  /** The first entry is an answer whose beginning is not here yet (`UI-50`). */
  private loading = false;
  private tools: CodeTools | undefined;
  /** The entries on the page, in order. */
  private entries: Array<{ key: string; view: EntryView }> = [];

  protected build({ connection, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    this.tools = {
      ...browserTools(this.ownerDocument.defaultView ?? window),
      texts: this.texts,
      folded: (block, folded) => this.folded(block, folded),
    };
    this.list.dataset["role"] = "messages";
    this.older.type = "button";
    this.older.hidden = true;
    this.older.dataset["role"] = "older";
    this.older.textContent = this.texts.say("conversation.older");
    this.older.addEventListener("click", () => connection.loadOlder());
    this.subchatLine.dataset["role"] = "subchat-line";
    this.subchatLine.hidden = true;
    this.mainChat = new MainChatButton(this.ownerDocument, this.texts, (id) =>
      connection.openChat(id),
    );
    connection.chats.subscribe(() => this.renamed());
    const view = this.ownerDocument.defaultView;
    if (view && "IntersectionObserver" in view) {
      this.olderInSight = new view.IntersectionObserver((seen) => {
        if (seen.some((entry) => entry.isIntersecting)) connection.loadOlder();
      });
    }
    if (view && "ResizeObserver" in view) {
      this.room = new view.ResizeObserver(() => {
        this.keepEnd();
        this.refreshPin();
      });
    }
    this.pin = new PinnedQuestion(this.ownerDocument, this.texts);
    const history = this.ownerDocument.createElement("div");
    history.dataset["role"] = "history";
    history.append(this.older, this.subchatLine, this.list);
    this.pictures = new PictureWindow(this.ownerDocument, this.texts);
    this.append(this.pin.root, history, this.pictures.element);
  }

  protected override show(conversation: Conversation): void {
    if (this.visit !== undefined && this.visit !== conversation.visit) {
      this.pin?.reset();
      this.pictures?.close();
      this.arriving = true;
      this.first = undefined;
      this.shown = 0;
      this.open = new Set();
      this.entries = [];
    }
    this.visit = conversation.visit;
    this.displayed = conversation;

    const first = firstKey(conversation.entries);
    const { entries } = conversation;
    // UI-50: the text of the first answer comes in place of the line that says it is loading.
    const wasLoading = this.loading;
    this.loading = entries.some((entry) => entry.kind === "agent" && entry.beginningMissing);
    const begun = wasLoading && !this.loading;
    const above =
      this.first !== undefined && first !== undefined && (first !== this.first || begun);
    this.first = first;
    const open = openRequests(entries);
    const waiting = [...open].some((id) => this.open.has(id));
    const sent = !above && entries.length > this.shown && entries.at(-1)?.kind === "user";
    // UI-38: what the owner sent, or a request that came to the end, is in sight once the hidden chat is shown again.
    const asked = this.atEnd && !waiting && open.size > 0;
    if (this.isAway() && (sent || asked)) this.arriving = true;
    this.open = open;
    this.shown = entries.length;

    const scroller = scrollerOf(this.list);
    if (scroller !== this.watched) {
      this.room?.disconnect();
      this.room?.observe(scroller);
      this.room?.observe(this.list);
      this.scrollTarget?.removeEventListener("scroll", this.scrolled);
      this.scrollTarget =
        scroller === this.ownerDocument.scrollingElement ? this.ownerDocument : scroller;
      this.scrollTarget.addEventListener("scroll", this.scrolled);
      this.watched = scroller;
    }
    // Loading earlier text or changing its style can move a request that is already visible.
    const request = waiting ? this.openRequest() : null;
    const requestTop = request?.getBoundingClientRect().top ?? 0;
    const below = scroller.scrollHeight - scroller.scrollTop;
    let kept = this.end.isKept(scroller);
    this.draw(conversation);
    // LAYOUT-9: what is hidden has no place of its own; the one from before counts when it is shown again.
    const away = this.isAway();
    if (away) {
      kept = false;
    } else if (this.arriving && entries.length > 0) {
      kept = this.arrive(scroller);
    } else if (request?.isConnected) {
      scroller.scrollTop += request.getBoundingClientRect().top - requestTop;
    } else if (above) {
      // UI-25: what came above moves nothing the owner sees.
      scroller.scrollTop = scroller.scrollHeight - below;
    } else if ((kept || sent) && !waiting) {
      // UI-38: the buttons of a request the owner is reading stay where they are.
      scroller.scrollTop = scroller.scrollHeight;
      kept = true;
    }
    if (!away) {
      this.end.remember(scroller, kept);
      this.atEnd = this.end.isKept(scroller);
    }

    const hidden = conversation.hasOlder === undefined;
    if (hidden !== this.older.hidden || above) {
      this.older.hidden = hidden;
      // Observed anew, it is told again that it is in sight, as when a short page came.
      this.olderInSight?.unobserve(this.older);
      if (!hidden) this.olderInSight?.observe(this.older);
    }
    this.refreshPin();
  }

  override disconnectedCallback(): void {
    super.disconnectedCallback();
    this.room?.disconnect();
    this.scrollTarget?.removeEventListener("scroll", this.scrolled);
    this.scrollTarget = undefined;
    this.watched = undefined;
    this.displayed = undefined;
    this.pin?.reset();
    this.pictures?.close();
  }

  private readonly scrolled = (): void => {
    if (this.watched && !this.isAway()) this.atEnd = this.end.isKept(this.watched);
    this.refreshPin();
  };

  private readonly refreshPin = (): void => {
    const scroller = this.watched;
    const pin = this.pin;
    const conversation = this.displayed;
    if (!pin || !scroller || !conversation) return;
    // Compare against the full space, including any row already reserved. Scrolling past
    // a question must never resize the history or move its scrollbar thumb.
    const reserve = !this.list.hidden && scroller.scrollHeight > this.clientHeight;
    pin.root.toggleAttribute("data-reserved", reserve);
    if (this.list.hidden) {
      pin.reset();
      return;
    }
    const top =
      scroller === this.ownerDocument.scrollingElement ? 0 : scroller.getBoundingClientRect().top;
    const index = reserve
      ? questionIndex(this.list.children, top, top + scroller.clientHeight)
      : undefined;
    const source = index === undefined ? undefined : conversation.entries[index];
    const target = index === undefined ? undefined : this.list.children[index];
    if (!target || source?.kind !== "user") {
      pin.bar.hidden = true;
      return;
    }
    pin.show(target, source.text, conversation.markdownVersion);
  };

  /** UI-38: less room for the conversation does not put its end out of sight, unless a request is open. */
  private keepEnd(): void {
    const scroller = this.watched;
    if (!scroller || this.isAway()) return;
    if (this.arriving && this.shown > 0) {
      this.end.remember(scroller, this.arrive(scroller));
      return;
    }
    if (this.open.size > 0 || !this.end.isKept(scroller)) return;
    scroller.scrollTop = scroller.scrollHeight;
    this.end.remember(scroller, true);
  }

  /** UI-48: unfolding ends the following of the end; after folding, the beginning of the block is in sight. */
  private folded(block: HTMLElement, folded: boolean): void {
    const scroller = scrollerOf(block);
    if (!folded) {
      this.end.forget();
    } else {
      const page = scroller === this.ownerDocument.scrollingElement;
      this.refreshPin();
      const edge = page ? 0 : scroller.getBoundingClientRect().top;
      const above = edge - block.getBoundingClientRect().top;
      if (above > 0) scroller.scrollTop -= above;
    }
    // UI-39: the buttons of a request after the block have moved.
    this.guard?.changed();
  }

  /** The conversation is not shown, as in a folded column. */
  private isAway(): boolean {
    return this.closest("[hidden]") !== null;
  }

  /**
   * UI-22: shows an open request from its beginning, since its buttons come after all of it, or else the end.
   * Tells whether the end is followed from now on.
   */
  private arrive(scroller: Element): boolean {
    this.arriving = false;
    // The room for the pinned question is taken first, or it would push the buttons of the request out of sight.
    this.refreshPin();
    const request = this.openRequest();
    if (request) {
      request.scrollIntoView({ block: "start" });
    } else {
      scroller.scrollTop = scroller.scrollHeight;
    }
    return this.end.isKept(scroller) && this.open.size === 0;
  }

  private openRequest(): Element | null {
    return this.list.querySelector('[data-role="request"][data-state="open"]');
  }

  private draw(conversation: Conversation): void {
    const { connection, tools } = this;
    if (!connection || !tools) return;
    const { entries, markdownVersion } = conversation;
    const choices = this.choices(connection, conversation.mode?.modes ?? []);
    const keys = entries.map(entryKey);
    const was = align(
      this.entries.map(({ key }) => key),
      keys,
    );
    this.entries = entries.map((entry, index) => {
      const known = this.entries[was[index] ?? -1];
      const view =
        known?.view ??
        new EntryView(this.ownerDocument, this.texts, entry.kind, tools, (picture) =>
          this.pictures?.open(picture),
        );
      view.update(entry, markdownVersion, choices);
      return { key: keys[index] ?? "", view };
    });
    place(
      this.list,
      this.entries.map(({ view }) => view.element),
    );
    this.list.hidden = PAIRING_STATES.has(conversation.state);
    this.drawSubchatLine(conversation);
  }

  /** The list of chats has changed, and the main chat may have come or have another title (`UI-67`). */
  private renamed(): void {
    const scroller = this.watched;
    if (!this.displayed || !scroller) return;
    const below = scroller.scrollHeight - scroller.scrollTop;
    const kept = this.end.isKept(scroller);
    if (!this.drawSubchatLine(this.displayed)) return;
    if (!this.isAway()) {
      // UI-25: a line that comes above moves nothing the owner sees.
      scroller.scrollTop = scroller.scrollHeight - below;
      this.end.remember(scroller, kept);
    }
    // UI-39: the buttons of a request under the line may have moved.
    this.guard?.changed();
  }

  /** Shows the line once the timeline is here from its beginning; whether anything of it has changed. */
  private drawSubchatLine({ state, fromStart }: Conversation): boolean {
    const { connection, subchatLine, mainChat } = this;
    if (!connection || !mainChat) return false;
    const was = subchatLine.hidden ? "" : subchatLine.textContent;
    const { current } = connection.chats.list;
    const chat = current === undefined ? undefined : connection.chats.find(current);
    const main = chat && connection.chats.mainOf(chat);
    subchatLine.hidden = !main || !fromStart || PAIRING_STATES.has(state);
    if (!main || subchatLine.hidden) return was !== "";
    mainChat.show(main, state === "connected");
    const forked = chat.without_fork !== true;
    if (subchatLine.childElementCount === 0 || forked === subchatLine.hasAttribute(WITHOUT_FORK)) {
      subchatLine.toggleAttribute(WITHOUT_FORK, !forked);
      const key = forked ? "conversation.subchat_forked" : "conversation.subchat_anew";
      subchatLine.replaceChildren(
        ...phraseNodes(this.ownerDocument, this.texts.compose(key, { title: [mainChat.element] })),
      );
    }
    return was !== subchatLine.textContent;
  }

  private choices(connection: ChatConnection, modes: readonly Mode[]): Choices {
    const ask = (confirming: Choices["confirming"]): void => {
      this.confirming = confirming;
      this.draw(connection.conversation);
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
  return first && entryKey(first);
}

/** Tells an entry from others while its chat is shown; equal entries have equal keys. */
function entryKey(entry: ConversationEntry): string {
  if (entry.kind === "agent") return `agent ${entry.id}`;
  // That the agent has not seen the pictures is told of an entry that is on the page already.
  return JSON.stringify(entry.kind === "user" ? { ...entry, unseen: undefined } : entry);
}

/**
 * The text of an answer or of the owner on the page: elements of the dialect, or text when it is not rendered
 * (`MD-20`, `UI-11`). Only a text that changed is parsed again.
 */
class ShownText {
  nodes: Node[] = [];
  private text: string | undefined;
  private version: string | undefined;
  private blocks: ShownBlocks | undefined;
  private plain: Text | undefined;
  private end: TextEnd | undefined;
  /** What the service said of the images of the text (`MD-22`). */
  private outcomes: PictureOutcomes = {};
  private readonly pictures: TextPictures;

  constructor(
    private readonly doc: Document,
    private readonly tools: CodeTools,
    openPicture: (picture: ShownPicture) => void,
  ) {
    this.pictures = new TextPictures(doc, tools.texts, openPicture);
  }

  update(
    text: string,
    version: string | undefined,
    end: TextEnd,
    outcomes: PictureOutcomes = {},
  ): void {
    const known = this.text === text && this.version === version && same(this.outcomes, outcomes);
    if (known && this.end === end) return;
    // The state of a block is for the same block only: in a text that did not just grow, all of them are new.
    if (!text.startsWith(this.text ?? "") || this.version !== version) this.blocks = undefined;
    this.text = text;
    this.version = version;
    this.end = end;
    this.outcomes = outcomes;
    const tree = parseAnswer(text, version, outcomes);
    if (tree) {
      this.plain = undefined;
      this.blocks ??= new ShownBlocks(this.doc, this.tools, this.pictures);
      this.blocks.update(tree, end);
      this.nodes = this.blocks.nodes;
    } else {
      this.blocks = undefined;
      this.plain ??= this.doc.createTextNode("");
      setText(this.plain, text);
      this.nodes = [this.plain];
    }
  }
}

/** A tool call or a request on the page, and all it was built from. */
interface ShownItem {
  readonly key: string;
  readonly from: readonly unknown[];
  readonly element: HTMLElement;
}

interface CommandLine {
  readonly call: ToolCallItem;
  readonly element: HTMLElement;
}

type Activity = ToolKind | "list" | "history" | "changes" | "test";

/** Only describe simple, familiar commands. The original title always stays in the list. */
function activity({ toolKind, title }: ToolCallItem): Activity {
  if (toolKind !== "execute") return toolKind;
  const command = /^(?:\/bin\/)?(?:ba|z)?sh -l?c (['"])(.*)\1$/u.exec(title)?.[2] ?? title;
  if (/[;&|\n`$<>]/u.test(command)) return "execute";
  const [program, action] = command.trim().split(/\s+/u, 2);
  switch (program) {
    case "ls":
      return "list";
    case "git":
      if (action === "log") return "history";
      if (action === "diff" || action === "status") return "changes";
      break;
    case "cat":
    case "head":
    case "tail":
      return "read";
    case "rg":
    case "grep":
    case "find":
      return "search";
    case "npm":
    case "pnpm":
    case "cargo":
    case "mvn":
    case "./mvnw":
      if (action === "test") return "test";
  }
  return "execute";
}

/** Keep the native disclosure and its open state as commands start and finish (UI-14). */
class CommandGroup {
  readonly element: HTMLDetailsElement;
  private readonly summary: HTMLElement;
  private readonly result: Text;

  constructor(
    doc: Document,
    private readonly texts: Texts,
  ) {
    this.element = doc.createElement("details");
    this.element.dataset["role"] = "commands";
    this.summary = doc.createElement("summary");
    this.result = doc.createTextNode("");
    this.summary.lang = texts.language;
    this.summary.append(pictureOf(doc, "terminal"), this.result);
    this.element.append(this.summary);
  }

  update(calls: CommandLine[], ended: boolean): void {
    const running = calls.findLast(({ call }) => call.status === "running");
    const current = ended ? undefined : running;
    this.summary.toggleAttribute("data-running", !!current);
    setText(
      this.result,
      current ? this.texts.say(`commands.activity_${activity(current.call)}`) : this.outcome(calls),
    );
    place(this.element, [this.summary, ...calls.map((line) => line.element)]);
  }

  private outcome(calls: CommandLine[]): string {
    const count = calls.length;
    for (const status of ["running", "failed", "declined"] as const) {
      if (calls.some(({ call }) => call.status === status)) {
        return this.texts.say(status === "running" ? "commands.unfinished" : `commands.${status}`, {
          count,
        });
      }
    }
    const first = calls[0];
    if (first && count === 1) return this.texts.say(`commands.completed_${activity(first.call)}`);
    const inspection = calls.every(({ call }) =>
      ["read", "search", "list", "history", "changes"].includes(activity(call)),
    );
    return this.texts.say(inspection ? "commands.inspected" : "commands.done", { count });
  }
}

/**
 * One entry of the conversation (`UI-19`). Each text segment has its own Markdown state.
 * Notices, errors and actions remain text nodes, never markup (`UI-11`).
 * What did not change stays on the page untouched (`UI-49`).
 */
class EntryView {
  readonly element: HTMLLIElement;
  private readonly text: ShownText;
  private readonly loading: HTMLElement;
  /** What a notice or an error says. */
  private words: Node[] | undefined;
  private items: ShownItem[] = [];
  private segments = new Map<string, { view: ShownText; element: HTMLElement }>();
  private commands?: CommandGroup;
  /** How the answer ended, as its mark says, and the nodes of the mark. */
  private ending: "interrupted" | "stopped" | undefined;
  private endingNodes: Node[] = [];
  /** The pictures of the owner, and the line that the agent has not seen them (`PIC-7`). */
  private pictures: Node[] = [];

  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    kind: ConversationEntry["kind"],
    private readonly tools: CodeTools,
    private readonly openPicture: (picture: ShownPicture) => void,
  ) {
    this.element = doc.createElement("li");
    this.element.dataset["kind"] = kind;
    this.text = new ShownText(doc, tools, openPicture);
    this.loading = mark(doc, "answer-loading", texts.say("conversation.loading"));
    if (kind === "user" || kind === "agent") {
      // LANG-5: nobody knows the language of what they wrote; what the client says among it is in its own.
      this.element.lang = "";
      this.loading.lang = texts.language;
    }
  }

  update(entry: ConversationEntry, version: string | undefined, choices: Choices): void {
    let content: Node[];
    // UI-50: a part of a text may read quite unlike the whole, so it is not shown.
    if (entry.kind === "notice" || entry.kind === "error") {
      // Such an entry never changes; another one has a view of its own.
      this.words ??= [
        mark(this.doc, "kind-label", this.texts.say(`conversation.${entry.kind}`)),
        ...wordsOf(this.doc, this.texts, entry),
      ];
      content = this.words;
    } else if (entry.kind === "user") {
      this.text.update(entry.text, version, "whole");
      this.showPictures(entry);
      content = this.text.nodes;
    } else {
      content = this.showAnswer(entry, version, choices);
      // UI-9: cut off by a lost connection, it is no longer shown as still arriving. UI-15: the owner stopped it.
      this.showEnding(entry.interrupted ? "interrupted" : entry.stopped ? "stopped" : undefined);
      this.element.toggleAttribute("data-pending", !this.ending && !entry.complete);
    }
    place(this.element, [...content, ...this.pictures, ...this.endingNodes]);
  }

  private showAnswer(
    entry: Extract<ConversationEntry, { kind: "agent" }>,
    version: string | undefined,
    choices: Choices,
  ): Node[] {
    const ended = entry.complete || !!entry.interrupted || !!entry.stopped;
    this.showItems(entry.items, choices, ended);
    const nodes: Node[] = [];
    const calls: CommandLine[] = [];
    const segments = new Map<string, { view: ShownText; element: HTMLElement }>();
    const dialect = isTooLong(entry.text) ? undefined : version;
    const parts = answerParts(entry);
    let key = "start";
    let index = 0;
    if (entry.beginningMissing) nodes.push(this.loading);
    for (const part of parts) {
      if (part.kind !== "text") {
        const item = this.items[index++];
        if (item) {
          key = item.key;
          if (part.kind === "tool") {
            calls.push({ call: part, element: item.element });
          } else {
            nodes.push(item.element);
          }
        }
      } else if (!entry.beginningMissing) {
        // The preceding action identifies a segment even when another segment has the same words.
        const segment = this.segments.get(key) ?? {
          view: new ShownText(this.doc, this.tools, this.openPicture),
          element: this.doc.createElement("div"),
        };
        segment.view.update(
          part.text,
          dialect,
          part === parts.at(-1) ? textEnd(entry) : "whole",
          part.pictures,
        );
        segment.element.toggleAttribute("data-intermediate", part.intermediate);
        place(segment.element, segment.view.nodes);
        nodes.push(segment.element);
        segments.set(key, segment);
      }
    }
    if (calls.length) {
      this.commands ??= new CommandGroup(this.doc, this.texts);
      this.commands.update(calls, ended);
      nodes.push(this.commands.element);
    }
    this.segments = segments;
    return nodes;
  }

  /** The pictures of an entry never change; that the agent has not seen them may come later. */
  private showPictures({ pictures, unseen }: Extract<ConversationEntry, { kind: "user" }>): void {
    if (!pictures) return;
    const { doc, texts } = this;
    if (this.pictures.length === 0) {
      this.pictures = [picturesElement(doc, texts, pictures, this.openPicture)];
    }
    if (unseen && this.pictures.length === 1) {
      const line = doc.createElement("p");
      line.dataset["role"] = "pictures-unseen";
      line.lang = texts.language;
      line.textContent = texts.say("picture.unseen", { pictures: pictures.length });
      this.pictures.push(line);
    }
  }

  private showItems(parts: readonly AnswerItem[], choices: Choices, ended: boolean): void {
    let modes = 0;
    let pictures = 0;
    const keys = parts.map((part) => {
      if (part.kind === "notice") return `mode ${modes++}`;
      if (part.kind === "picture") return `picture ${part.picture?.address ?? pictures++}`;
      return part.kind === "tool" ? `tool ${part.toolId}` : `request ${part.requestId}`;
    });
    const was = align(
      this.items.map(({ key }) => key),
      keys,
    );
    this.items = parts.map((part, index) => {
      const unfinished = ended && part.kind === "tool" && part.status === "running";
      const from = [{ ...part, offset: undefined }, unfinished, ...choicesFor(part, choices)];
      const known = this.items[was[index] ?? -1];
      if (known && same(known.from, from)) return known;
      const element =
        part.kind === "picture"
          ? this.pictureElement(part)
          : answerItemElement(this.doc, this.texts, part, choices, unfinished);
      return { key: keys[index] ?? "", from, element };
    });
  }

  /** A picture between the texts of the answer, or in its place the reason why it is not shown (`PIC-28`). */
  private pictureElement({ picture, problem }: PictureItem): HTMLElement {
    const { doc, texts } = this;
    const box = doc.createElement("div");
    box.dataset["role"] = "answer-picture";
    box.lang = texts.language;
    box.append(
      picture
        ? pictureButton(doc, texts, picture, texts.say("picture"), this.openPicture, true)
        : pictureProblem(doc, texts, problem),
    );
    return box;
  }

  private showEnding(ending: "interrupted" | "stopped" | undefined): void {
    if (ending === this.ending) return;
    this.ending = ending;
    this.element.toggleAttribute("data-interrupted", ending === "interrupted");
    this.element.toggleAttribute("data-stopped", ending === "stopped");
    this.endingNodes = [];
    if (!ending) return;
    const said = mark(this.doc, ending, this.texts.say(`conversation.${ending}`));
    said.lang = this.texts.language;
    this.endingNodes = [this.doc.createTextNode(" "), said];
  }
}

/** A notice or an error in words; the names in it are text with marks (`UI-11`). */
function wordsOf(
  doc: Document,
  texts: Texts,
  entry: Extract<ConversationEntry, { kind: "notice" | "error" }>,
): Node[] {
  if (entry.kind === "error") {
    return "error" in entry
      ? errorWords(doc, texts, entry.error)
      : [doc.createTextNode(texts.say(`problem.${entry.problem}`))];
  }
  if (!("mode" in entry)) return [doc.createTextNode(texts.say(`notice.${entry.notice}`))];
  const mode = nameNodes(doc, texts, entry.mode);
  return phraseNodes(
    doc,
    entry.notice === "mode_owner"
      ? texts.compose("notice.mode_owner", { mode, device: nameNodes(doc, texts, entry.device) })
      : texts.compose(`notice.${entry.notice}`, { mode }),
  );
}

function textEnd(entry: ConversationEntry): TextEnd {
  if (entry.kind !== "agent") return "whole";
  if (entry.interrupted || entry.stopped) return "cut";
  return entry.complete ? "whole" : "growing";
}

/** What a request shows and does besides what it says itself: the modes of its options, and the one to confirm. */
function choicesFor(part: AnswerItem, { modes, confirming }: Choices): unknown[] {
  if (part.kind !== "request") return [];
  return [
    part.options.map((option) => modes.find(({ id }) => id === option.mode_id)),
    confirming?.requestId === part.requestId ? confirming.optionId : undefined,
  ];
}

/**
 * A tool call is one line with its title and, in an element of its own, its status (`UI-14`). A request shows the size of its details, its
 * title, all of its details with runs and direction characters as marks, then one button per option
 * (`UI-12`); allowing buttons and declining ones differ by `data-option-kind`. Once the request is answered or
 * closed, all its buttons are disabled and the chosen one is marked (`UI-13`).
 */
function answerItemElement(
  doc: Document,
  texts: Texts,
  part: Exclude<AnswerItem, PictureItem>,
  choices: Choices,
  unfinished: boolean,
): HTMLElement {
  if (part.kind === "notice") {
    const notice = doc.createElement("div");
    notice.dataset["kind"] = "notice";
    notice.lang = texts.language;
    notice.append(
      mark(doc, "kind-label", texts.say("conversation.notice")),
      ...wordsOf(doc, texts, part),
    );
    return notice;
  }
  if (part.kind === "tool") {
    const line = doc.createElement("div");
    line.dataset["role"] = "tool";
    line.dataset["toolKind"] = part.toolKind;
    const state = unfinished ? "unfinished" : part.status;
    line.dataset["status"] = state;
    const status = mark(doc, "tool-status", texts.say(`tool.${state}`));
    status.lang = texts.language;
    line.append(...nameNodes(doc, texts, part.title), " — ", status);
    return line;
  }
  const box = doc.createElement("section");
  box.dataset["role"] = "request";
  box.lang = texts.language;
  box.dataset["state"] = part.state;
  box.dataset["toolKind"] = part.toolKind;

  const { shown, cut } = withoutCut(part.details);
  const size = doc.createElement("p");
  size.dataset["role"] = "request-size";
  if (cut) size.dataset["cut"] = "";
  size.textContent = sizeLine(texts, sizeOf(shown), cut);
  box.append(size);

  const title = doc.createElement("p");
  title.dataset["role"] = "request-title";
  title.lang = "";
  title.append(...nameNodes(doc, texts, part.title));
  box.append(title);

  if (part.details !== "") {
    const details = doc.createElement("pre");
    details.dataset["role"] = "request-details";
    details.lang = "";
    details.append(...pieceNodes(doc, texts, detailsPieces(shown)));
    if (cut) {
      const line = mark(doc, "cut", texts.say("details.cut"));
      line.lang = texts.language;
      details.append(line);
    }
    box.append(details);
  }

  const options = doc.createElement("div");
  options.dataset["role"] = "request-options";
  for (const option of part.options) {
    const choice = doc.createElement("button");
    choice.type = "button";
    choice.lang = "";
    choice.dataset["option"] = option.id;
    choice.dataset["optionKind"] = option.kind;
    choice.append(...nameNodes(doc, texts, option.label));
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
      const line: (string | Node[])[] = texts.compose("mode.line", {
        mode: nameNodes(doc, texts, mode.label),
      });
      changes.append(...phraseNodes(doc, line), propertiesElement(doc, texts, mode));
      options.append(changes);
      const { confirming } = choices;
      const asked = confirming?.requestId === part.requestId && confirming.optionId === option.id;
      if (asked && part.state === "open") {
        options.append(
          confirmElement(
            doc,
            texts,
            mode,
            "switch",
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
