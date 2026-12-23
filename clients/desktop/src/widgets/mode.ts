import {
  isFree,
  keysNotice,
  whyUnavailable,
  type ChatMode,
  type Conversation,
  type Mode,
} from "@crawdad/shared";
import { button, confirmElement, propertiesElement } from "./mode-parts";
import { detailsPieces } from "../details";
import { nameNodes, phraseNodes, pieceNodes } from "./marks";
import type { ButtonGuard } from "./guard";
import { MoreBelow } from "./more-below";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/** Whose mode the open list changes. */
type Target = "chat" | "new-chat";

/**
 * `mode`: the mode of the chat and the list to change it (`UI-27`–`UI-30`), and in the open list the mode of
 * new chats with a list of its own (`UI-32`). It is drawn again only when
 * something it shows has changed, so the parts of an answer do not take the focus from its buttons.
 */
export class ModeWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private readonly scrolled = new MoreBelow(this.box);
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  private open: Target | undefined;
  /** The free mode the owner chose and has not confirmed yet (`UI-29`). */
  private confirming: string | undefined;
  private visit: number | undefined;
  private drawn = "";

  protected build({ connection, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    this.box.dataset["role"] = "mode";
    this.box.setAttribute("aria-label", this.texts.say("mode.label"));
    this.append(this.box);
  }

  protected override show({ state, mode, visit }: Conversation): void {
    // The open list changes the chat it was opened in.
    if (visit !== this.visit) this.close();
    this.visit = visit;
    this.box.hidden = mode === undefined || PAIRING_STATES.has(state);
    if (mode === undefined) return;
    if (state !== "connected") this.close();
    const drawing = JSON.stringify([state, mode, this.open, this.confirming]);
    if (drawing === this.drawn) return;
    this.drawn = drawing;
    this.scrolled.fill(this.parts(mode, state === "connected"), this.texts.say("more-below"));
  }

  private parts(mode: ChatMode, connected: boolean): HTMLElement[] {
    const { ownerDocument: doc, texts } = this;
    const { current, answering, modes, newChat } = mode;
    const line = this.line("mode", "mode.line", current);
    const parts: HTMLElement[] = [line];
    const keys = keysNotice(texts, current);
    if (keys !== undefined) {
      // UI-55: the owner sees that this agent can read the device keys while they work with it.
      const notice = doc.createElement("p");
      notice.dataset["role"] = "mode-keys";
      notice.textContent = keys;
      parts.push(notice);
    }

    if (answering) {
      const next = doc.createElement("p");
      next.dataset["role"] = "mode-next";
      next.append(
        ...phraseNodes(
          doc,
          texts.compose("mode.next", {
            current: nameNodes(doc, texts, answering.label),
            next: nameNodes(doc, texts, current.label),
          }),
        ),
      );
      parts.push(next);
    }
    if (modes.length < 2) {
      // UI-28: the one mode of an agent cannot be changed, so what it allows is always in sight.
      parts.push(propertiesElement(doc, texts, current));
      return parts;
    }
    const change = button(doc, texts.say(this.open ? "mode.close" : "mode.change"), () => {
      if (this.open) this.close();
      else this.open = mode.empty ? "new-chat" : "chat";
      this.redraw();
    });
    change.dataset["role"] = "mode-change";
    change.setAttribute("aria-expanded", String(this.open !== undefined));
    change.disabled = !connected;
    line.append(" ", change);
    if (!this.open) return parts;

    const forNew = this.open === "new-chat";
    const newLine = this.line("new-chat-mode", "mode.new_chats_line", newChat);
    const changeNew = button(doc, texts.say(forNew ? "mode.back" : "mode.change"), () => {
      this.open = forNew ? "chat" : "new-chat";
      this.confirming = undefined;
      this.redraw();
    });
    changeNew.dataset["role"] = "new-chat-mode-change";
    changeNew.setAttribute("aria-expanded", String(forNew));
    // UI-27: an empty chat has no mode of its own to go back to.
    if (!mode.empty) newLine.append(" ", changeNew);
    // The list stands under the line of the mode it changes.
    if (forNew) parts.push(newLine, this.list(modes, newChat));
    else parts.push(this.list(modes, current), newLine);
    return parts;
  }

  private line(role: string, words: "mode.line" | "mode.new_chats_line", mode: Mode): HTMLElement {
    const { ownerDocument: doc, texts } = this;
    const line = doc.createElement("p");
    line.dataset["role"] = `${role}-line`;
    const label = doc.createElement("strong");
    label.dataset["role"] = `${role}-label`;
    if (isFree(mode)) label.dataset["free"] = "";
    label.append(...nameNodes(doc, texts, mode.label));
    line.append(...phraseNodes(doc, texts.compose(words, { mode: [label] })));
    return line;
  }

  private list(modes: readonly Mode[], current: Mode): HTMLElement {
    const { ownerDocument: doc, texts } = this;
    const list = doc.createElement("ul");
    list.dataset["role"] = "mode-list";
    for (const mode of modes) {
      const item = doc.createElement("li");
      item.dataset["mode"] = mode.id;
      const choose = button(doc, nameNodes(doc, texts, mode.label), () => this.choose(mode));
      choose.dataset["role"] = "mode-choice";
      choose.disabled = !mode.available;
      if (isFree(mode)) choose.dataset["free"] = "";
      if (mode.id === current.id) choose.setAttribute("aria-current", "true");
      const description = doc.createElement("p");
      description.dataset["role"] = "mode-description";
      description.append(...pieceNodes(doc, texts, detailsPieces(mode.description)));
      item.append(choose, description, propertiesElement(doc, texts, mode));
      const why = whyUnavailable(texts, mode);
      if (why !== undefined) {
        const reason = doc.createElement("p");
        reason.dataset["role"] = "mode-unavailable";
        reason.textContent = why;
        item.append(reason);
      }
      if (this.confirming === mode.id) {
        item.append(
          confirmElement(
            doc,
            texts,
            mode,
            this.open === "new-chat" ? "start_new" : "switch",
            () => this.set(mode),
            () => {
              this.confirming = undefined;
              this.redraw();
            },
            (yes) => this.guard?.hold(yes, `mode ${this.visit} ${this.open} ${mode.id}`),
          ),
        );
      }
      list.append(item);
    }
    return list;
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

  private close(): void {
    this.open = undefined;
    this.confirming = undefined;
  }

  private redraw(): void {
    if (this.connection) this.show(this.connection.conversation);
  }
}
