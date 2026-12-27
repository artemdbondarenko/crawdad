import type {
  ChatFailure,
  ChatList,
  ChatSort,
  Conversation,
  SessionSummary,
} from "@crawdad/shared";
import { isMicrophoneOn } from "../voice/dictation";
import { ChatMenu } from "./chat-menu";
import { errorWords } from "./error-words";
import type { ButtonGuard } from "./guard";
import { pictureOf, type Icon } from "./icons";
import { mark, phraseNodes } from "./marks";
import { scrollerOf } from "./scroll";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

const SORTS: readonly ChatSort[] = ["last_turn", "created", "title"];

/** How long a name may be (`SES-37`). */
const LONGEST_NAME = 100;

/** One chat of the list and what was drawn in it. */
interface Item {
  readonly element: HTMLLIElement;
  readonly choice: HTMLButtonElement;
  /** The button **⋯**. */
  readonly more: HTMLButtonElement;
  chat: SessionSummary;
  drawn: string;
}

/**
 * `chat-list`: every chat with its title, the time of its last turn and a mark of its state (`UI-20`), the way
 * they are sorted and the switch **Waiting for me** (`UI-21`); choosing one shows it (`UI-22`). Each has a menu
 * (`UI-60`) and can be renamed in its row (`UI-61`). The element of a chat stays the same while the list changes,
 * so that the focus and the place in the list are kept.
 */
export class ChatListWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly sort = this.ownerDocument.createElement("select");
  private readonly waitingFirst = this.ownerDocument.createElement("input");
  private readonly items = this.ownerDocument.createElement("ol");
  private readonly none = this.ownerDocument.createElement("p");
  private readonly failure = this.ownerDocument.createElement("p");
  private readonly known = new Map<string, Item>();
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  private menu: { readonly id: string; readonly menu: ChatMenu } | undefined;
  /** The chat whose title the owner is changing, and the field with it. */
  private renaming: { readonly id: string; readonly field: HTMLInputElement } | undefined;
  private saidFailure: ChatFailure | undefined;
  private connected = false;
  /** The microphone is on, for the chat that is shown (`VOICE-6`). */
  private listening = false;

  protected build({ connection, dictation, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    const doc = this.ownerDocument;
    const { box, sort, waitingFirst, items, none, failure } = this;
    box.dataset["role"] = "chats";
    box.setAttribute("aria-label", this.texts.say("chats.label"));

    sort.dataset["role"] = "chat-sort";
    for (const value of SORTS) {
      const option = doc.createElement("option");
      option.value = value;
      option.textContent = this.texts.say(`chats.sort.${value}`);
      sort.append(option);
    }
    sort.addEventListener("change", () => {
      const chosen = SORTS.find((value) => value === sort.value);
      if (chosen) connection.chats.setSort(chosen);
    });
    waitingFirst.type = "checkbox";
    waitingFirst.dataset["role"] = "waiting-first";
    waitingFirst.addEventListener("change", () =>
      connection.chats.setWaitingFirst(waitingFirst.checked),
    );
    const controls = doc.createElement("div");
    controls.dataset["role"] = "chat-controls";
    const sortLabel = doc.createElement("label");
    sortLabel.append(...phraseNodes(doc, this.texts.compose("chats.sort_by", { choice: [sort] })));
    const waitingLabel = doc.createElement("label");
    waitingLabel.append(waitingFirst, " ", this.texts.say("chats.waiting_first"));
    controls.append(sortLabel, waitingLabel);

    items.dataset["role"] = "chat-list";
    none.dataset["role"] = "chats-none";
    none.textContent = this.texts.say("chats.none");
    failure.dataset["role"] = "chats-failure";
    failure.setAttribute("role", "alert");
    failure.hidden = true;
    box.append(controls, failure, items, none);
    this.append(box);

    const listens = (): boolean => isMicrophoneOn(dictation.state);
    this.listening = listens();
    dictation.subscribe(() => {
      if (listens() === this.listening) return;
      this.listening = listens();
      this.draw(connection.chats.list);
    });
    connection.chats.subscribe((list) => this.draw(list));
    this.draw(connection.chats.list);
  }

  protected override show({ state }: Conversation): void {
    this.box.hidden = PAIRING_STATES.has(state);
    const connected = state === "connected";
    if (connected === this.connected) return;
    this.connected = connected;
    if (!connected) this.menu?.menu.close();
    for (const { choice, more } of this.known.values()) {
      choice.disabled = !connected;
      more.disabled = !connected;
    }
  }

  private draw({ chats, sort, waitingFirst, current, failure }: ChatList): void {
    this.sort.value = sort;
    this.waitingFirst.checked = waitingFirst;
    this.none.hidden = chats.length > 0;
    this.sayFailure(failure);

    const elements = chats.map((chat) => this.item(chat, chat.session_id === current));
    const listed = new Set(chats.map((chat) => chat.session_id));
    for (const id of this.known.keys()) if (!listed.has(id)) this.known.delete(id);
    if (this.menu && !listed.has(this.menu.id)) this.menu.menu.close();
    if (this.renaming && !listed.has(this.renaming.id)) this.renaming = undefined;
    const { children } = this.items;
    if (
      children.length === elements.length &&
      elements.every((element, index) => element === children[index])
    ) {
      return;
    }
    const scroller = scrollerOf(this);
    const place = scroller.scrollTop;
    this.arrange(elements);
    scroller.scrollTop = place;
  }

  /**
   * Puts the rows in this order. The one with the focus is never taken off the page, the others move around it, so
   * that neither the focus nor what the owner is typing is disturbed (`UI-61`).
   */
  private arrange(elements: readonly HTMLElement[]): void {
    const { items } = this;
    const kept = new Set<Element>(elements);
    for (const child of [...items.children]) if (!kept.has(child)) child.remove();
    const focused = this.ownerDocument.activeElement;
    const still = elements.findIndex((element) => element.contains(focused));
    elements.forEach((element, index) => {
      if (index < still) items.insertBefore(element, elements[still] ?? null);
      else if (index > still) items.append(element);
    });
  }

  /** Says why the last change of a chat failed (`UI-64`), once for each. */
  private sayFailure(failure: ChatFailure | undefined): void {
    if (failure === this.saidFailure) return;
    this.saidFailure = failure;
    const { failure: line, ownerDocument: doc, texts } = this;
    line.hidden = failure === undefined;
    if (!failure) {
      line.replaceChildren();
      return;
    }
    const reason = errorWords(doc, texts, failure.error);
    if (failure.title === undefined) {
      line.replaceChildren(...reason);
      return;
    }
    const chat = titleOf(doc, failure.title);
    line.replaceChildren(
      ...phraseNodes(doc, texts.compose("chats.failure", { chat: [chat], reason })),
    );
  }

  private openMenu(item: Item): void {
    const { connection, guard, texts } = this;
    const { chat, choice, more } = item;
    const again = this.menu?.id === chat.session_id;
    this.menu?.menu.close(again);
    if (again || !connection || !guard || !this.connected) return;
    const id = chat.session_id;
    const entries = [
      { key: "rename", words: texts.say("chats.menu.rename"), act: () => this.rename(item) },
    ];
    // SES-38: an archived chat cannot be pinned.
    if (!chat.archived) {
      entries.push({
        key: "pin",
        words: texts.say(chat.pinned ? "chats.menu.unpin" : "chats.menu.pin"),
        act: () => {
          choice.focus({ preventScroll: true });
          connection.pinChat(id, !chat.pinned);
        },
      });
    }
    const menu = new ChatMenu(more, more.getAttribute("aria-label") ?? "", entries, guard, () => {
      this.menu = undefined;
    });
    this.menu = { id, menu };
    menu.open();
  }

  /** Puts a field with the title in the place of the title (`UI-61`); another one that is open is left. */
  private rename(item: Item): void {
    this.endRenaming();
    const id = item.chat.session_id;
    const field = this.ownerDocument.createElement("input");
    field.type = "text";
    field.dataset["role"] = "chat-new-title";
    field.setAttribute("aria-label", this.texts.say("chats.new_title"));
    field.lang = "";
    field.maxLength = LONGEST_NAME;
    field.value = item.chat.title;
    field.addEventListener("keydown", (event) => {
      // These keys belong to the input method while it composes a word.
      if (event.isComposing) return;
      if (event.key === "Enter") {
        event.preventDefault();
        const empty = field.value.trim() === "";
        // Without a connection what was typed stays in the field.
        if (empty || this.connection?.renameChat(id, field.value)) this.endRenaming(true);
      } else if (event.key === "Escape") {
        event.preventDefault();
        event.stopPropagation();
        this.endRenaming(true);
      }
    });
    this.renaming = { id, field };
    item.element.prepend(field);
    this.redraw();
    field.focus();
    field.select();
  }

  private endRenaming(back = false): void {
    if (!this.renaming) return;
    const { id, field } = this.renaming;
    this.renaming = undefined;
    field.remove();
    this.redraw();
    if (back) this.known.get(id)?.choice.focus({ preventScroll: true });
  }

  private redraw(): void {
    if (this.connection) this.draw(this.connection.chats.list);
  }

  private item(chat: SessionSummary, current: boolean): HTMLLIElement {
    const doc = this.ownerDocument;
    let item = this.known.get(chat.session_id);
    if (!item) {
      const choice = doc.createElement("button");
      choice.type = "button";
      choice.dataset["role"] = "chat-choice";
      choice.disabled = !this.connected;
      choice.addEventListener("click", () => this.connection?.openChat(chat.session_id));
      const more = doc.createElement("button");
      more.type = "button";
      more.dataset["role"] = "chat-more";
      more.setAttribute("aria-haspopup", "menu");
      more.setAttribute("aria-expanded", "false");
      more.disabled = !this.connected;
      more.append(pictureOf(doc, "more"));
      const element = doc.createElement("li");
      element.append(choice, more);
      const created: Item = { element, choice, more, chat, drawn: "" };
      more.addEventListener("click", () => this.openMenu(created));
      element.addEventListener("contextmenu", (event) => {
        // The field has a menu of its own, with Paste.
        if (event.target instanceof HTMLInputElement || !this.connected) return;
        event.preventDefault();
        if (this.menu?.id !== created.chat.session_id) this.openMenu(created);
      });
      item = created;
      this.known.set(chat.session_id, item);
    }
    item.chat = chat;
    const listening = current && this.listening;
    const renaming = this.renaming?.id === chat.session_id;
    const drawing = JSON.stringify([chat, current, listening, renaming]);
    if (drawing === item.drawn) return item.element;
    item.drawn = drawing;

    const { choice, more } = item;
    more.setAttribute("aria-label", this.texts.say("chats.menu", { title: chat.title }));
    choice.dataset["chatState"] = chat.state;
    if (current) choice.setAttribute("aria-current", "true");
    else choice.removeAttribute("aria-current");
    const time = doc.createElement("time");
    time.dataset["role"] = "chat-time";
    time.dateTime = chat.last_turn_at;
    time.textContent = this.texts.dateTime(new Date(chat.last_turn_at));
    // The title is the owner's text, shown as text only (UI-11).
    const title = titleOf(doc, chat.title);
    // What the row cuts off (UI-61).
    title.title = chat.title;
    title.hidden = renaming;
    // The field takes the whole width.
    more.hidden = renaming;
    choice.replaceChildren(title, " ", time);
    // UI-20: an idle chat has no mark.
    if (chat.state !== "idle") {
      choice.append(" ", mark(doc, "chat-mark", this.texts.say(`chats.${chat.state}`)));
    }
    if (chat.pinned) {
      choice.append(" ", signOf(doc, "chat-pinned", "pin", this.texts.say("chats.pinned")));
    }
    if (listening) {
      const words = this.texts.say("chats.microphone_on");
      choice.append(" ", signOf(doc, "chat-listening", "microphone", words));
    }
    return item.element;
  }
}

/** The title of a chat, whose language nobody knows (`LANG-5`), as text only. */
function titleOf(doc: Document, words: string): HTMLSpanElement {
  const title = mark(doc, "chat-title", words);
  title.lang = "";
  return title;
}

/** A picture in the row of a chat, with words for a screen reader. */
function signOf(doc: Document, role: string, icon: Icon, words: string): HTMLSpanElement {
  const sign = mark(doc, role, "");
  sign.setAttribute("role", "img");
  sign.setAttribute("aria-label", words);
  sign.append(pictureOf(doc, icon));
  return sign;
}
