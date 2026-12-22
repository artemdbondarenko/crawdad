import type { Conversation } from "@crawdad/shared";
import { Widget } from "./widget";

/** `status`: the state of the connection (`UI-1`, `UI-5`). */
export class StatusWidget extends Widget {
  private readonly line = this.ownerDocument.createElement("p");

  protected build(): void {
    this.line.dataset["role"] = "status";
    this.append(this.line);
  }

  protected override show(conversation: Conversation): void {
    this.line.dataset["state"] = conversation.state;
    this.line.textContent = this.texts.say(`status.${conversation.state}`);
  }
}
