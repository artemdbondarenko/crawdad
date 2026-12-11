import type { Conversation } from "@crawdad/shared";
import { PAIRING_STATES, Widget, type WidgetContext } from "./widget";

/** `composer`: the text field, Send and Stop (`UI-2`, `UI-15`, `UI-18`). */
export class ComposerWidget extends Widget {
  private readonly form = this.ownerDocument.createElement("form");
  private readonly input = this.ownerDocument.createElement("textarea");
  private readonly send = this.ownerDocument.createElement("button");
  private readonly stop = this.ownerDocument.createElement("button");

  protected build({ connection }: WidgetContext): void {
    const { form, input, send, stop } = this;
    form.dataset["role"] = "chat";
    // UI-18: several lines; autocomplete off keeps the browser from restoring the text after a reload.
    input.name = "text";
    input.autocomplete = "off";
    input.setAttribute("aria-label", "Message");
    send.type = "submit";
    send.textContent = "Send";
    // UI-15: shown while an answer is under way and the agent can stop it.
    stop.type = "button";
    stop.dataset["role"] = "stop";
    stop.textContent = "Stop";
    stop.addEventListener("click", () => connection.stop());
    form.append(input, send, stop);

    form.addEventListener("submit", (event) => {
      event.preventDefault();
      const text = input.value.trim();
      if (text !== "" && connection.send(text)) input.value = "";
    });

    // UI-18: a plain Enter stays a line break; Ctrl+Enter or Cmd+Enter sends, not while composing.
    input.addEventListener("keydown", (event) => {
      if (event.key !== "Enter" || !(event.ctrlKey || event.metaKey)) return;
      if (event.isComposing || input.disabled) return;
      event.preventDefault();
      form.requestSubmit();
    });

    this.append(form);
  }

  protected override show(conversation: Conversation): void {
    this.input.disabled = !conversation.canSend;
    this.send.disabled = !conversation.canSend;
    this.stop.hidden = !conversation.canStop;
    this.form.hidden = PAIRING_STATES.has(conversation.state);
  }
}
