import type { Conversation } from "@crawdad/shared";
import { PAIRING_STATES, Widget, type WidgetContext } from "./widget";

/** `new-chat`: New chat (`UI-16`), hidden on the pairing screen. */
export class NewChatWidget extends Widget {
  private readonly button = this.ownerDocument.createElement("button");

  protected build(context: WidgetContext): void {
    // UI-16: asks nothing. The page comes back with an empty chat; the old one stays in the service.
    this.button.type = "button";
    this.button.dataset["role"] = "new-chat";
    this.button.textContent = "New chat";
    this.button.addEventListener("click", () => context.reload());
    this.append(this.button);
  }

  protected override show(conversation: Conversation): void {
    this.button.hidden = PAIRING_STATES.has(conversation.state);
  }
}
