import type { ChatList, ChatSort, Conversation, SessionSummary } from "@crawdad/shared";
import { isMicrophoneOn } from "../voice/dictation";
import { pictureOf } from "./icons";
import { mark } from "./marks";
import { scrollerOf } from "./scroll";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

const SORTS: ReadonlyArray<readonly [ChatSort, string]> = [
  ["last_turn", "Last message"],
  ["created", "Newest"],
  ["title", "Title"],
];

/** The marks of `UI-20`; an idle chat has none. */
const STATE_MARKS: Partial<Record<SessionSummary["state"], string>> = {
  answering: "Answering…",
  waiting: "Waiting for you",
  interrupted: "Interrupted",
};

/** One chat of the list and what was drawn in it. */
interface Item {
  readonly element: HTMLLIElement;
  readonly choice: HTMLButtonElement;
  drawn: string;
}

/**
 * `chat-list`: every chat with its title, the time of its last turn and a mark of its state (`UI-20`), the way
 * they are sorted and the switch **Waiting for me** (`UI-21`); choosing one shows it (`UI-22`). The element of a
 * chat stays the same while the list changes, so that the focus and the place in the list are kept.
 */
export class ChatListWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly sort = this.ownerDocument.createElement("select");
  private readonly waitingFirst = this.ownerDocument.createElement("input");
  private readonly items = this.ownerDocument.createElement("ol");
  private readonly none = this.ownerDocument.createElement("p");
  private readonly known = new Map<string, Item>();
  private connection: ChatConnection | undefined;
  private connected = false;
  /** The microphone is on, for the chat that is shown (`VOICE-6`). */
  private listening = false;

  protected build({ connection, dictation }: WidgetContext): void {
    this.connection = connection;
    const doc = this.ownerDocument;
    const { box, sort, waitingFirst, items, none } = this;
    box.dataset["role"] = "chats";
    box.setAttribute("aria-label", "Chats");

    sort.dataset["role"] = "chat-sort";
    for (const [value, text] of SORTS) {
      const option = doc.createElement("option");
      option.value = value;
      option.textContent = text;
      sort.append(option);
    }
    sort.addEventListener("change", () => {
      const chosen = SORTS.find(([value]) => value === sort.value);
      if (chosen) connection.chats.setSort(chosen[0]);
    });
    waitingFirst.type = "checkbox";
    waitingFirst.dataset["role"] = "waiting-first";
    waitingFirst.addEventListener("change", () =>
      connection.chats.setWaitingFirst(waitingFirst.checked),
    );
    const controls = doc.createElement("div");
    controls.dataset["role"] = "chat-controls";
    const sortLabel = doc.createElement("label");
    sortLabel.append("Sort by ", sort);
    const waitingLabel = doc.createElement("label");
    waitingLabel.append(waitingFirst, " Waiting for me");
    controls.append(sortLabel, waitingLabel);

    items.dataset["role"] = "chat-list";
    none.dataset["role"] = "chats-none";
    none.textContent = "No chats yet";
    box.append(controls, items, none);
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
    for (const { choice } of this.known.values()) choice.disabled = !connected;
  }

  private draw({ chats, sort, waitingFirst, current }: ChatList): void {
    this.sort.value = sort;
    this.waitingFirst.checked = waitingFirst;
    this.none.hidden = chats.length > 0;

    const elements = chats.map((chat) => this.item(chat, chat.session_id === current));
    const listed = new Set(chats.map((chat) => chat.session_id));
    for (const id of this.known.keys()) if (!listed.has(id)) this.known.delete(id);
    const { children } = this.items;
    if (
      children.length === elements.length &&
      elements.every((element, index) => element === children[index])
    ) {
      return;
    }
    const focused = this.ownerDocument.activeElement;
    const scroller = scrollerOf(this);
    const place = scroller.scrollTop;
    this.items.replaceChildren(...elements);
    scroller.scrollTop = place;
    if (focused instanceof HTMLElement && this.items.contains(focused)) {
      focused.focus({ preventScroll: true });
    }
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
      const element = doc.createElement("li");
      element.append(choice);
      item = { element, choice, drawn: "" };
      this.known.set(chat.session_id, item);
    }
    const listening = current && this.listening;
    const drawing = JSON.stringify([chat.title, chat.last_turn_at, chat.state, current, listening]);
    if (drawing === item.drawn) return item.element;
    item.drawn = drawing;

    const { choice } = item;
    choice.dataset["chatState"] = chat.state;
    if (current) choice.setAttribute("aria-current", "true");
    else choice.removeAttribute("aria-current");
    const time = doc.createElement("time");
    time.dataset["role"] = "chat-time";
    time.dateTime = chat.last_turn_at;
    time.textContent = new Date(chat.last_turn_at).toLocaleString(undefined, {
      dateStyle: "short",
      timeStyle: "short",
    });
    // The title is the owner's text, shown as text only (UI-11).
    choice.replaceChildren(mark(doc, "chat-title", chat.title), " ", time);
    const state = STATE_MARKS[chat.state];
    if (state !== undefined) choice.append(" ", mark(doc, "chat-mark", state));
    if (listening) {
      const sign = mark(doc, "chat-listening", "");
      sign.setAttribute("role", "img");
      sign.setAttribute("aria-label", "Microphone on");
      sign.append(pictureOf(doc, "microphone"));
      choice.append(" ", sign);
    }
    return item.element;
  }
}
