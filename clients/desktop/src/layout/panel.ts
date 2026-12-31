import type { Texts } from "@crawdad/shared";
import { pictureOf } from "../widgets/icons";
import { scrolledIn } from "./columns";

/** The widgets the panel shows and hides, as far as the layout has them. */
export interface PanelPlaces {
  /** The widgets `changes` and `change`, each only where it stands in no column. */
  readonly files: HTMLElement | undefined;
  readonly code: HTMLElement | undefined;
  readonly conversation: HTMLElement | undefined;
}

/**
 * The changes in place of the conversation, where the layout has no columns for them (`VIEW-1`, `VIEW-8`): the files or
 * the code of one, under a line with the way back. It moves no widget of the layout, it only hides those not shown.
 */
export class ChangesPanel {
  private readonly head: HTMLElement;
  private readonly toFiles: HTMLButtonElement;
  private readonly waiting: HTMLElement;
  private readonly listeners = new Set<() => void>();
  private places: PanelPlaces = { files: undefined, code: undefined, conversation: undefined };
  private open = false;
  private showsCode = false;
  /** What the owner opened the panel with; it gets the focus back. */
  private opener: HTMLElement | undefined;
  /** How far everything was scrolled in what is hidden: a browser may forget that. */
  private readonly scrolled = new Map<HTMLElement, ReadonlyMap<Element, number>>();

  /** `changed` is called after the owner opened or closed the panel, or chose what it shows. */
  constructor(
    private readonly doc: Document,
    private readonly texts: Texts,
    private readonly changed: () => void,
  ) {
    this.head = doc.createElement("div");
    this.head.dataset["role"] = "changes-head";
    const toChat = this.button("changes-back", texts.say("changes.back_to_chat"));
    toChat.addEventListener("click", () => {
      this.close();
      this.opener?.focus({ preventScroll: true });
    });
    this.toFiles = this.button("changes-to-files", texts.say("changes.back_to_files"));
    this.toFiles.addEventListener("click", () => {
      this.choose(true, false);
      const file = this.places.files?.querySelector<HTMLElement>("[role=treeitem][tabindex='0']");
      (file ?? toChat).focus({ preventScroll: true });
    });
    // The line is there before its words, so that a screen reader says them when they come.
    this.waiting = doc.createElement("p");
    this.waiting.dataset["role"] = "changes-waiting";
    this.waiting.role = "status";
    this.head.append(toChat, this.toFiles, this.waiting);
  }

  /** Says next to the way back whether the chat waits for the owner's answer. */
  wait(isWaiting: boolean): void {
    const said = isWaiting ? this.texts.say("changes.chat_waiting") : "";
    if (this.waiting.textContent !== said) this.waiting.textContent = said;
  }

  /** The layout has the files outside a column, so there is something to open. */
  get isOffered(): boolean {
    return this.places.files !== undefined;
  }

  get isOpen(): boolean {
    return this.open;
  }

  /** Calls `listener` whenever the panel is offered, opened or closed. */
  subscribe(listener: () => void): void {
    this.listeners.add(listener);
  }

  /** Takes the widgets of another variant; an open panel stays open in it. */
  place(places: PanelPlaces): void {
    const { files, code, conversation } = this.places;
    for (const widget of [files, code, conversation]) if (widget) widget.hidden = false;
    this.head.remove();
    this.scrolled.clear();
    this.places = places;
    this.show(this.open && (places.files ?? places.code) !== undefined, this.showsCode);
  }

  toggle(opener: HTMLElement): void {
    this.opener = opener;
    this.choose(!this.open, this.showsCode);
  }

  close(): void {
    if (this.open) this.choose(false, this.showsCode);
  }

  /** The owner chose a file: its code takes the place of the files, if the panel is where it is shown. */
  openCode(): void {
    if (!this.places.code) return;
    this.choose(true, true);
    if (this.doc.activeElement?.closest("[hidden]")) this.toFiles.focus({ preventScroll: true });
  }

  private choose(open: boolean, showsCode: boolean): void {
    this.show(open, showsCode);
    this.changed();
  }

  private show(open: boolean, showsCode: boolean): void {
    const { files, code, conversation } = this.places;
    this.open = open;
    this.showsCode = showsCode;
    const shown = open ? (showsCode ? (code ?? files) : (files ?? code)) : undefined;
    // What comes scrolls back at the end: only without what goes it has its room.
    this.hide(conversation, open);
    this.hide(files, shown !== files);
    this.hide(code, shown !== code);
    this.toFiles.hidden = shown !== code || !files;
    if (shown && this.head.parentElement !== shown) shown.prepend(this.head);
    for (const widget of [conversation, shown]) if (widget) this.scrollBack(widget);
    for (const listener of this.listeners) listener();
  }

  private hide(widget: HTMLElement | undefined, hides: boolean): void {
    if (!widget || widget.hidden === hides) return;
    if (hides) this.scrolled.set(widget, scrolledIn(widget));
    widget.hidden = hides;
  }

  private scrollBack(widget: HTMLElement): void {
    if (widget.hidden) return;
    for (const [element, top] of this.scrolled.get(widget) ?? []) element.scrollTop = top;
    this.scrolled.delete(widget);
  }

  private button(role: string, words: string): HTMLButtonElement {
    const button = this.doc.createElement("button");
    button.type = "button";
    button.dataset["role"] = role;
    button.append(pictureOf(this.doc, "foldLeft"), words);
    return button;
  }
}
