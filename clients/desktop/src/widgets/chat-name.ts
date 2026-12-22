import type { ChatList, Conversation } from "@crawdad/shared";
import { PAIRING_STATES, Widget, type WidgetContext } from "./widget";

/**
 * `chat-name`: the title of the chat that is shown, or **New chat** for an empty one (`UI-40`). On the pairing
 * screen the title is taken off the page, not only hidden.
 */
export class ChatNameWidget extends Widget {
  private readonly heading = this.ownerDocument.createElement("h2");
  private pairing = true;
  private name = "";

  protected build({ connection }: WidgetContext): void {
    this.heading.dataset["role"] = "chat-name";
    this.append(this.heading);
    connection.chats.subscribe((list) => this.follow(list));
    this.follow(connection.chats.list);
  }

  protected override show({ state }: Conversation): void {
    this.pairing = PAIRING_STATES.has(state);
    this.draw();
  }

  private follow({ chats, current }: ChatList): void {
    // A chat the list does not tell of yet has no name to show, and it is not a new one.
    this.name =
      current === undefined
        ? this.texts.say("chat.new")
        : (chats.find((chat) => chat.session_id === current)?.title ?? "");
    this.draw();
  }

  private draw(): void {
    const { heading } = this;
    const name = this.pairing ? "" : this.name;
    heading.hidden = this.pairing;
    if (heading.textContent === name) return;
    // The title is the owner's text, shown as text only (UI-11); the tooltip has what one line cuts off.
    heading.textContent = name;
    heading.title = name;
  }
}
