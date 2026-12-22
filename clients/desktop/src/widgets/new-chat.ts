import type { Conversation } from "@crawdad/shared";
import { PAIRING_STATES, Widget, type WidgetContext } from "./widget";

/** `new-chat`: New chat (`UI-16`), hidden on the pairing screen. */
export class NewChatWidget extends Widget {
  private readonly button = this.ownerDocument.createElement("button");

  protected build({ connection }: WidgetContext): void {
    // UI-16: asks nothing and stops nothing; the chat that was shown goes on in the service.
    this.button.type = "button";
    this.button.dataset["role"] = "new-chat";
    this.button.textContent = this.texts.say("chat.new");
    this.button.addEventListener("click", () => connection.newChat());
    this.append(this.button);
  }

  protected override show(conversation: Conversation): void {
    this.button.hidden = PAIRING_STATES.has(conversation.state);
  }
}
