import {
  chatTitle,
  type ChatFailure,
  type ChatList,
  type ChatSort,
  type Conversation,
  type SessionSummary,
  type Texts,
} from "@crawdad/shared";
import { isMicrophoneOn } from "../voice/dictation";
import { ChatMenu, type MenuEntry } from "./chat-menu";
import { DeleteQuestion, isBusy } from "./delete-chat";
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
 * (`UI-60`), can be renamed in its row (`UI-61`) and deleted after a question (`UI-63`). The archived ones are in a block of their own under the list,
 * folded at first (`UI-62`). The element of a chat stays the same while the list changes, so that the focus and the
 * place in the list are kept.
 */
export class ChatListWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly sort = this.ownerDocument.createElement("select");
  private readonly waitingFirst = this.ownerDocument.createElement("input");
  private readonly items = this.ownerDocument.createElement("ol");
  private readonly archiveToggle = this.ownerDocument.createElement("button");
  private readonly archived = this.ownerDocument.createElement("ol");
  private readonly none = this.ownerDocument.createElement("p");
  private readonly failure = this.ownerDocument.createElement("p");
  private readonly recordLeft = this.ownerDocument.createElement("p");
  private readonly known = new Map<string, Item>();
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  private menu: { readonly id: string; readonly menu: ChatMenu } | undefined;
  /** The chat whose title the owner is changing, and the field with it. */
  private renaming: { readonly id: string; readonly field: HTMLInputElement } | undefined;
  /** The question whether to delete a chat. */
  private deleting: { readonly id: string; readonly question: DeleteQuestion } | undefined;
  /** The archive is unfolded. */
  private unfolded = false;
  private saidFailure: ChatFailure | undefined;
  private saidRecordLeft: string | undefined;
  private connected = false;
  /** The microphone is on, for the chat that is shown (`VOICE-6`). */
  private listening = false;

  protected build({ connection, dictation, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    const doc = this.ownerDocument;
    const { box, sort, waitingFirst, items, archiveToggle, archived, none, failure, recordLeft } =
      this;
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
    archiveToggle.type = "button";
    archiveToggle.dataset["role"] = "archive-toggle";
    archiveToggle.addEventListener("click", () => {
      this.unfolded = !this.unfolded;
      this.redraw();
      if (this.unfolded) archived.scrollIntoView({ block: "nearest" });
    });
    archived.dataset["role"] = "archive-list";
    // The heading is beside the list, not around the archive, so that the layout can keep it in sight (UI-62).
    recordLeft.dataset["role"] = "chat-record-left";
    recordLeft.setAttribute("role", "status");
    box.append(controls, failure, recordLeft, items, none, archiveToggle, archived);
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
    if (!connected) {
      this.menu?.menu.close();
      this.deleting?.question.close();
    }
    for (const { choice, more } of this.known.values()) {
      choice.disabled = !connected;
      more.disabled = !connected;
    }
  }

  private draw(list: ChatList): void {
    this.drawRows(list);
    const { failure, recordLeft } = list;
    if (failure !== this.saidFailure) {
      this.saidFailure = failure;
      this.sayFailure(failure);
    }
    if (recordLeft !== this.saidRecordLeft) {
      this.saidRecordLeft = recordLeft;
      const words = recordLeft === undefined ? [] : this.recordLeftWords(recordLeft);
      this.recordLeft.replaceChildren(...words);
    }
  }

  private drawRows({ chats, archive, sort, waitingFirst, current }: ChatList): void {
    const { items, archived, archiveToggle } = this;
    this.sort.value = sort;
    this.waitingFirst.checked = waitingFirst;
    this.none.hidden = chats.length + archive.length > 0;
    archiveToggle.hidden = archive.length === 0;
    const heading = this.texts.say("chats.archive", { count: archive.length });
    archiveToggle.textContent = heading;
    archived.setAttribute("aria-label", heading);
    archiveToggle.setAttribute("aria-expanded", String(this.unfolded));

    const all = [...chats, ...archive];
    for (const chat of all) this.item(chat, chat.session_id === current);
    const listed = new Set(all.map((chat) => chat.session_id));
    for (const id of this.known.keys()) if (!listed.has(id)) this.known.delete(id);
    if (this.menu && !listed.has(this.menu.id)) this.menu.menu.close();
    if (this.renaming && !listed.has(this.renaming.id)) this.renaming = undefined;
    if (this.deleting && !listed.has(this.deleting.id)) this.deleting.question.close();
    if (this.menu) {
      const chat = this.known.get(this.menu.id)?.chat;
      if (chat) this.menu.menu.setDisabled("archive", !chat.archived && isBusy(chat));
    }

    const rows = this.rowsOf(chats, items);
    const archivedRows = this.rowsOf(archive, archived);
    this.keepRenamed(rows, archivedRows);
    const scroller = scrollerOf(this);
    const place = scroller.scrollTop;
    const focused = this.ownerDocument.activeElement;
    const moved = [this.arrange(items, rows), this.arrange(archived, archivedRows)].includes(true);
    archived.hidden = !this.unfolded || archivedRows.length === 0;
    if (!moved) return;
    scroller.scrollTop = place;
    // A row that went from one list to the other has lost the focus on the way.
    if (!(focused instanceof HTMLElement) || !this.box.contains(focused)) return;
    if (focused !== this.ownerDocument.activeElement || focused.closest("[hidden]")) {
      const to = focused.closest("[hidden]") ? archiveToggle : focused;
      to.focus({ preventScroll: true });
    }
  }

  private rowsOf(chats: readonly SessionSummary[], list: HTMLElement): HTMLElement[] {
    return chats.flatMap((chat) => {
      const item = this.known.get(chat.session_id);
      if (!item) return [];
      // The menu was made for a chat of the other list.
      if (this.menu?.id === chat.session_id && !list.contains(item.element)) {
        this.menu.menu.close(this.menu.menu.element.contains(this.ownerDocument.activeElement));
      }
      return [item.element];
    });
  }

  /** The row whose title the owner is changing stays in the list where it is seen until that ends (`UI-61`). */
  private keepRenamed(rows: HTMLElement[], archivedRows: HTMLElement[]): void {
    const element = this.renaming && this.known.get(this.renaming.id)?.element;
    if (!element) return;
    const [list, here, there] = this.items.contains(element)
      ? [this.items, rows, archivedRows]
      : [this.archived, archivedRows, rows];
    const at = there.indexOf(element);
    if (at < 0 || !list.contains(element) || list.hidden) return;
    there.splice(at, 1);
    here.splice([...list.children].indexOf(element), 0, element);
  }

  /**
   * Puts the rows of a list in this order; false when they are. The one with the focus is not taken off the page
   * while it stays in its list: the others move around it, so that neither the focus nor what the owner is typing is
   * disturbed (`UI-61`).
   */
  private arrange(items: HTMLElement, elements: readonly HTMLElement[]): boolean {
    const { children } = items;
    if (
      children.length === elements.length &&
      elements.every((element, index) => element === children[index])
    ) {
      return false;
    }
    const kept = new Set<Element>(elements);
    for (const child of [...items.children]) if (!kept.has(child)) child.remove();
    const focused = this.ownerDocument.activeElement;
    const still = elements.findIndex(
      (element) => items.contains(element) && element.contains(focused),
    );
    elements.forEach((element, index) => {
      if (index < still) items.insertBefore(element, elements[still] ?? null);
      else if (index > still) items.append(element);
    });
    return true;
  }

  /** Says why the last change of a chat failed (`UI-64`), once for each. */
  private sayFailure(failure: ChatFailure | undefined): void {
    const { failure: line, ownerDocument: doc, texts } = this;
    const changed = failure?.error.code === "chat_changed" && this.known.get(failure.sessionId);
    if (changed) {
      // UI-63: the owner is asked again, for the chat as it is now, and the question says why.
      line.hidden = true;
      this.askToDelete(changed.chat, true);
      return;
    }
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
    const chat = titleOf(doc, texts, failure.title);
    line.replaceChildren(
      ...phraseNodes(doc, texts.compose("chats.failure", { chat: [chat], reason })),
    );
  }

  private recordLeftWords(title: string): Node[] {
    const { ownerDocument: doc, texts } = this;
    return phraseNodes(
      doc,
      texts.compose("chats.record_left", { chat: [titleOf(doc, texts, title)] }),
    );
  }

  private askToDelete(chat: SessionSummary, again = false): void {
    const { connection, guard, texts } = this;
    if (!connection || !guard || !this.connected) return;
    this.deleting?.question.close();
    const question = new DeleteQuestion(this.ownerDocument, chat, again, {
      texts,
      guard,
      confirm: () => connection.deleteChat(chat),
      closed: () => {
        // A browser tells of it later, when another question may be open.
        if (this.deleting?.question === question) this.deleting = undefined;
      },
    });
    this.deleting = { id: chat.session_id, question };
    question.open(this);
  }

  private openMenu(item: Item): void {
    const { connection, guard, texts } = this;
    const { chat, choice, more } = item;
    const again = this.menu?.id === chat.session_id;
    this.menu?.menu.close(again);
    if (again || !connection || !guard || !this.connected) return;
    const id = chat.session_id;
    const entries: MenuEntry[] = [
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
    entries.push({
      key: "archive",
      words: texts.say(chat.archived ? "chats.menu.unarchive" : "chats.menu.archive"),
      // SES-39: not while it answers.
      disabled: !chat.archived && isBusy(chat),
      act: () => {
        choice.focus({ preventScroll: true });
        connection.archiveChat(id, !chat.archived);
      },
    });
    entries.push({
      key: "delete",
      words: texts.say("chats.menu.delete"),
      apart: true,
      // As it is now, not when the menu was opened.
      act: () => this.askToDelete(item.chat),
    });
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
    // Before the row goes where it belongs now, so that the focus goes with it.
    if (back) this.known.get(id)?.choice.focus({ preventScroll: true });
    this.redraw();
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
    more.setAttribute(
      "aria-label",
      this.texts.say("chats.menu", { title: chatTitle(this.texts, chat.title).words }),
    );
    choice.dataset["chatState"] = chat.state;
    if (current) choice.setAttribute("aria-current", "true");
    else choice.removeAttribute("aria-current");
    const time = doc.createElement("time");
    time.dataset["role"] = "chat-time";
    time.dateTime = chat.last_turn_at;
    time.textContent = this.texts.dateTime(new Date(chat.last_turn_at));
    // The title is the owner's text, shown as text only (UI-11).
    const title = titleOf(doc, this.texts, chat.title);
    // What the row cuts off (UI-61).
    title.title = title.textContent;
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

/** The title of a chat as text only. */
function titleOf(doc: Document, texts: Texts, name: string): HTMLSpanElement {
  const { words, lang } = chatTitle(texts, name);
  const title = mark(doc, "chat-title", words);
  title.lang = lang;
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
