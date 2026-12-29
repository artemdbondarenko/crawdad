import {
  isFree,
  keysNotice,
  modeBrief,
  whyUnavailable,
  type ChatMode,
  type Conversation,
  type Mode,
} from "@crawdad/shared";
import { button, confirmElement, propertiesElement } from "./mode-parts";
import { detailsPieces } from "../details";
import { iconButton } from "./icons";
import { nameNodes, phraseNodes, pieceNodes } from "./marks";
import type { ButtonGuard } from "./guard";
import { MoreBelow } from "./more-below";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/** Whose mode the open list changes. */
type Target = "chat" | "new-chat";

/** A part of the widget that has the focus: its role, and the mode it belongs to in the list. */
interface Focus {
  readonly role: string;
  readonly mode: string | undefined;
}

/**
 * `mode`: a small switch with the mode of the chat, and a pop-up with the list to change it (`UI-27`–`UI-30`); in
 * the pop-up the mode of new chats with a list of its own (`UI-32`). It is drawn again only when
 * something it shows has changed, so the parts of an answer do not take the focus from its buttons.
 */
export class ModeWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly line = this.ownerDocument.createElement("div");
  private readonly popup = this.ownerDocument.createElement("div");
  private readonly scrolled = new MoreBelow(this.popup);
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  private open: Target | undefined;
  /** The free mode the owner chose and has not confirmed yet (`UI-29`). */
  private confirming: string | undefined;
  /** The modes whose details are unfolded. */
  private readonly unfolded = new Set<string>();
  private visit: number | undefined;
  private drawn = "";

  protected build({ connection, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    this.box.dataset["role"] = "mode";
    this.box.setAttribute("aria-label", this.texts.say("mode.label"));
    this.line.dataset["role"] = "mode-line";
    this.popup.dataset["role"] = "mode-popup";
    this.popup.hidden = true;
    this.box.append(this.line, this.popup);
    this.append(this.box);
  }

  protected override show({ state, mode, visit }: Conversation): void {
    // The open list changes the chat it was opened in.
    if (visit !== this.visit) this.close();
    this.visit = visit;
    this.box.hidden = mode === undefined || PAIRING_STATES.has(state);
    if (mode === undefined) return;
    if (state !== "connected") this.close();
    const drawing = JSON.stringify([state, mode, this.open, this.confirming, [...this.unfolded]]);
    if (drawing === this.drawn) return;
    this.drawn = drawing;
    const focused = this.focused();
    this.line.replaceChildren(...this.lineParts(mode, state === "connected"));
    this.popup.hidden = this.open === undefined;
    this.scrolled.fill(this.popupParts(mode), this.texts.say("more-below"));
    if (focused !== undefined) this.focusAgain(focused);
  }

  /** What is always in sight: the notes of `UI-55` and `UI-30`, and the switch. */
  private lineParts({ current, answering }: ChatMode, connected: boolean): HTMLElement[] {
    const { ownerDocument: doc, texts } = this;
    const parts: HTMLElement[] = [];
    const keys = keysNotice(texts, current);
    // UI-55: the owner sees that this agent can read the device keys while they work with it.
    if (keys !== undefined) parts.push(this.paragraph("mode-keys", [keys]));
    if (answering) {
      const words: (string | Node[])[] = texts.compose("mode.next", {
        current: nameNodes(doc, texts, answering.label),
        next: nameNodes(doc, texts, current.label),
      });
      parts.push(this.paragraph("mode-next", phraseNodes(doc, words)));
    }
    const label = this.label("mode-label", current);
    const change = button(doc, [label], () => {
      if (this.open) this.close();
      else this.openPopup();
      this.redraw();
    });
    change.dataset["role"] = "mode-change";
    const name = texts.say("mode.line", { mode: label.textContent ?? "" });
    change.setAttribute("aria-label", name);
    // The label is cut when there is no room for it.
    change.title = name;
    change.setAttribute("aria-expanded", String(this.open !== undefined));
    change.disabled = !connected;
    parts.push(change);
    return parts;
  }

  private popupParts(mode: ChatMode): HTMLElement[] {
    if (this.open === undefined) return [];
    const { ownerDocument: doc, texts } = this;
    const { current, modes, newChat } = mode;
    // UI-28: the one mode of an agent cannot be changed, only read about.
    if (modes.length < 2) return [this.details(current)];
    const forNew = this.open === "new-chat";
    const confirming = modes.find(({ id }) => id === this.confirming);
    if (confirming) return [this.confirmation(confirming, forNew)];

    const label = this.label("new-chat-mode-label", newChat);
    const newLine = this.paragraph(
      "new-chat-mode-line",
      phraseNodes(doc, texts.compose("mode.new_chats_line", { mode: [label] })),
    );
    // UI-27: an empty chat has no mode of its own to go back to.
    if (!mode.empty) {
      const changeNew = button(doc, texts.say(forNew ? "mode.back" : "mode.change"), () => {
        this.open = forNew ? "chat" : "new-chat";
        this.redraw();
      });
      changeNew.dataset["role"] = "new-chat-mode-change";
      newLine.append(" ", changeNew);
    }
    // The list stands under the line of the mode it changes.
    return forNew ? [newLine, this.list(modes, newChat)] : [this.list(modes, current), newLine];
  }

  private paragraph(role: string, content: readonly (string | Node)[]): HTMLElement {
    const line = this.ownerDocument.createElement("p");
    line.dataset["role"] = role;
    line.append(...content);
    return line;
  }

  /** The name of a mode, as the adapter gives it in every language (`LANG-2`). */
  private label(role: string, mode: Mode): HTMLElement {
    const label = this.ownerDocument.createElement("span");
    label.dataset["role"] = role;
    if (isFree(mode)) label.dataset["free"] = "";
    label.append(...nameNodes(this.ownerDocument, this.texts, mode.label));
    return label;
  }

  private list(modes: readonly Mode[], current: Mode): HTMLElement {
    const list = this.ownerDocument.createElement("ul");
    list.dataset["role"] = "mode-list";
    list.append(...modes.map((mode) => this.entry(mode, mode.id === current.id)));
    return list;
  }

  private entry(mode: Mode, isCurrent: boolean): HTMLElement {
    const { ownerDocument: doc, texts } = this;
    const item = doc.createElement("li");
    item.dataset["mode"] = mode.id;
    const label = this.label("mode-name", mode);
    const brief = modeBrief(texts, mode).map((text) => {
      const line = doc.createElement("span");
      line.dataset["role"] = "mode-brief";
      line.textContent = text;
      return line;
    });
    const choose = button(doc, [label, ...brief], () => this.choose(mode));
    choose.dataset["role"] = "mode-choice";
    choose.disabled = !mode.available;
    if (isFree(mode)) choose.dataset["free"] = "";
    if (isCurrent) choose.setAttribute("aria-current", "true");

    const unfolded = this.unfolded.has(mode.id);
    const more = doc.createElement("button");
    more.type = "button";
    more.dataset["role"] = "mode-more";
    iconButton(more, "unfold", texts.say("mode.details", { mode: label.textContent ?? "" }));
    more.setAttribute("aria-expanded", String(unfolded));
    more.addEventListener("click", () => {
      if (!this.unfolded.delete(mode.id)) this.unfolded.add(mode.id);
      this.redraw();
    });
    item.append(choose, more);

    const why = whyUnavailable(texts, mode);
    if (why !== undefined) item.append(this.paragraph("mode-unavailable", [why]));
    if (unfolded) item.append(this.details(mode));
    return item;
  }

  /** The description and every property of a mode (`UI-28`). */
  private details(mode: Mode): HTMLElement {
    const { ownerDocument: doc, texts } = this;
    const details = doc.createElement("div");
    details.dataset["role"] = "mode-details";
    details.append(
      this.paragraph("mode-description", pieceNodes(doc, texts, detailsPieces(mode.description))),
      propertiesElement(doc, texts, mode),
    );
    return details;
  }

  /** The warning before a free mode, in the place of the list (`UI-29`). */
  private confirmation(mode: Mode, forNew: boolean): HTMLElement {
    const box = confirmElement(
      this.ownerDocument,
      this.texts,
      mode,
      forNew ? "start_new" : "switch",
      () => this.set(mode),
      () => {
        this.confirming = undefined;
        this.redraw();
        this.focusAgain({ role: "mode-choice", mode: mode.id });
      },
      (yes) => this.guard?.hold(yes, `mode ${this.visit} ${this.open} ${mode.id}`),
    );
    // It takes the focus itself, never its button that allows (UI-39).
    box.tabIndex = -1;
    box.setAttribute("aria-label", box.querySelector("p")?.textContent ?? "");
    return box;
  }

  private choose(mode: Mode): void {
    const modes = this.connection?.conversation.mode;
    if (mode.id === (this.open === "new-chat" ? modes?.newChat : modes?.current)?.id) {
      this.done();
    } else if (isFree(mode)) {
      this.confirming = mode.id;
    } else {
      this.set(mode);
      return;
    }
    this.redraw();
  }

  private set(mode: Mode): void {
    const sent =
      this.open === "new-chat"
        ? this.connection?.setNewChatMode(mode.id)
        : this.connection?.setMode(mode.id);
    if (sent) this.done();
    this.redraw();
  }

  /** After a choice for new chats the owner is back at the chat, where the line shows what is set. */
  private done(): void {
    if (this.open === "new-chat" && !this.connection?.conversation.mode?.empty) {
      this.open = "chat";
      this.confirming = undefined;
    } else {
      this.close();
    }
  }

  private openPopup(): void {
    this.open = this.connection?.conversation.mode?.empty ? "new-chat" : "chat";
    this.ownerDocument.addEventListener("pointerdown", this.leave);
    this.ownerDocument.addEventListener("focusin", this.leave);
    this.ownerDocument.addEventListener("keydown", this.escape);
  }

  private close(): void {
    this.open = undefined;
    this.confirming = undefined;
    this.unfolded.clear();
    this.ownerDocument.removeEventListener("pointerdown", this.leave);
    this.ownerDocument.removeEventListener("focusin", this.leave);
    this.ownerDocument.removeEventListener("keydown", this.escape);
  }

  /** The owner went on elsewhere on the page. */
  private readonly leave = ({ target }: Event): void => {
    if (target instanceof Node && this.box.contains(target)) return;
    this.close();
    this.redraw();
  };

  private readonly escape = (event: KeyboardEvent): void => {
    if (event.key !== "Escape" || event.isComposing || event.defaultPrevented) return;
    event.preventDefault();
    this.close();
    this.redraw();
    this.switchButton()?.focus({ preventScroll: true });
  };

  private switchButton(): HTMLElement | null {
    return this.line.querySelector<HTMLElement>('[data-role="mode-change"]');
  }

  /** Which part has the focus, so that the one drawn in its place can take it. */
  private focused(): Focus | undefined {
    const active = this.ownerDocument.activeElement;
    if (!(active instanceof HTMLElement) || !this.box.contains(active)) return undefined;
    const mode = active.closest<HTMLElement>("[data-mode]")?.dataset["mode"];
    return { role: active.dataset["role"] ?? "", mode };
  }

  private focusAgain({ role, mode }: Focus): void {
    const same = [...this.box.querySelectorAll<HTMLElement>("[data-role]")].find(
      (element) =>
        element.dataset["role"] === role &&
        element.closest<HTMLElement>("[data-mode]")?.dataset["mode"] === mode,
    );
    const next =
      // UI-39: the button that allows something never gets the focus from the client.
      (role === "mode-confirm-yes" ? undefined : same) ??
      this.popup.querySelector<HTMLElement>('[data-role="mode-confirm"]') ??
      this.switchButton();
    next?.focus({ preventScroll: true });
  }

  private redraw(): void {
    if (this.connection) this.show(this.connection.conversation);
  }
}
