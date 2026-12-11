import type { ConnectionState, Conversation } from "@crawdad/shared";
import { Widget } from "./widget";

const STATE_LABELS: Record<ConnectionState, string> = {
  connecting: "Connecting…",
  connected: "Connected",
  lost: "Connection lost",
  unpaired: "This device is not paired",
  revoked: "This device was unpaired",
  wrong_address: "Open this page at the address Crawdad prints when it starts",
};

/** `status`: the state of the connection (`UI-1`, `UI-5`). */
export class StatusWidget extends Widget {
  private readonly line = this.ownerDocument.createElement("p");

  protected build(): void {
    this.line.dataset["role"] = "status";
    this.append(this.line);
  }

  protected override show(conversation: Conversation): void {
    this.line.dataset["state"] = conversation.state;
    this.line.textContent = STATE_LABELS[conversation.state];
  }
}
