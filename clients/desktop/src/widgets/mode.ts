import {
  isFree,
  whyUnavailable,
  type ChatMode,
  type Conversation,
  type Mode,
} from "@crawdad/shared";
import { button, confirmElement, propertiesElement } from "./mode-parts";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/**
 * `mode`: the mode of the chat and the list to change it (`UI-27`–`UI-30`). It is drawn again only when
 * something it shows has changed, so the parts of an answer do not take the focus from its buttons.
 */
export class ModeWidget extends Widget {
  private readonly box = this.ownerDocument.createElement("section");
  private connection: ChatConnection | undefined;
  private open = false;
  /** The free mode the owner chose and has not confirmed yet (`UI-29`). */
  private confirming: string | undefined;
  private drawn = "";

  protected build({ connection }: WidgetContext): void {
    this.connection = connection;
    this.box.dataset["role"] = "mode";
    this.box.setAttribute("aria-label", "Mode of the chat");
    this.append(this.box);
  }

  protected override show({ state, mode }: Conversation): void {
    this.box.hidden = mode === undefined || PAIRING_STATES.has(state);
    if (mode === undefined) return;
    if (state !== "connected") this.close();
    const drawing = JSON.stringify([state, mode, this.open, this.confirming]);
    if (drawing === this.drawn) return;
    this.drawn = drawing;
    this.box.replaceChildren(...this.parts(mode, state === "connected"));
  }

  private parts(mode: ChatMode, connected: boolean): HTMLElement[] {
    const doc = this.ownerDocument;
    const { current, answering, modes } = mode;
    const line = doc.createElement("p");
    line.dataset["role"] = "mode-line";
    const label = doc.createElement("strong");
    label.dataset["role"] = "mode-label";
    if (isFree(current)) label.dataset["free"] = "";
    label.textContent = current.label;
    line.append("Mode: ", label);
    const parts: HTMLElement[] = [line];

    if (answering) {
      const next = doc.createElement("p");
      next.dataset["role"] = "mode-next";
      next.textContent = `Now: ${answering.label}. From the next message: ${current.label}.`;
      parts.push(next);
    }
    if (modes.length < 2) {
      // UI-28: the one mode of an agent cannot be changed, so what it allows is always in sight.
      parts.push(propertiesElement(doc, current));
      return parts;
    }
    const change = button(doc, this.open ? "Close" : "Change", () => {
      if (this.open) this.close();
      else this.open = true;
      this.redraw();
    });
    change.dataset["role"] = "mode-change";
    change.setAttribute("aria-expanded", String(this.open));
    change.disabled = !connected;
    line.append(" ", change);
    if (this.open) parts.push(this.list(modes, current));
    return parts;
  }

  private list(modes: readonly Mode[], current: Mode): HTMLElement {
    const doc = this.ownerDocument;
    const list = doc.createElement("ul");
    list.dataset["role"] = "mode-list";
    for (const mode of modes) {
      const item = doc.createElement("li");
      item.dataset["mode"] = mode.id;
      const choose = button(doc, mode.label, () => this.choose(mode));
      choose.dataset["role"] = "mode-choice";
      choose.disabled = !mode.available;
      if (isFree(mode)) choose.dataset["free"] = "";
      if (mode.id === current.id) choose.setAttribute("aria-current", "true");
      const description = doc.createElement("p");
      description.dataset["role"] = "mode-description";
      description.textContent = mode.description;
      item.append(choose, description, propertiesElement(doc, mode));
      const why = whyUnavailable(mode);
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
            mode,
            () => this.set(mode),
            () => {
              this.confirming = undefined;
              this.redraw();
            },
          ),
        );
      }
      list.append(item);
    }
    return list;
  }

  private choose(mode: Mode): void {
    if (mode.id === this.connection?.conversation.mode?.current.id) {
      this.close();
    } else if (isFree(mode)) {
      this.confirming = mode.id;
    } else {
      this.set(mode);
      return;
    }
    this.redraw();
  }

  private set(mode: Mode): void {
    if (this.connection?.setMode(mode.id)) this.close();
    this.redraw();
  }

  private close(): void {
    this.open = false;
    this.confirming = undefined;
  }

  private redraw(): void {
    if (this.connection) this.show(this.connection.conversation);
  }
}
