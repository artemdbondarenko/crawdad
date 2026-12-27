import type { ChatList, Conversation } from "@crawdad/shared";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/**
 * `chat-name`: the title of the chat that is shown, or **New chat** for an empty one (`UI-40`). On the pairing
 * screen the title is taken off the page, not only hidden.
 */
export class ChatNameWidget extends Widget {
  private readonly heading = this.ownerDocument.createElement("h2");
  private pairing = true;
  private name = "";
  /** The name is the title of a chat, whose language nobody knows (`LANG-5`), and not a word of the client. */
  private titled = false;

  protected build({ connection }: WidgetContext): void {
    this.heading.dataset["role"] = "chat-name";
    this.append(this.heading);
    connection.chats.subscribe((list) => this.follow(connection, list));
    this.follow(connection, connection.chats.list);
  }

  protected override show({ state }: Conversation): void {
    this.pairing = PAIRING_STATES.has(state);
    this.draw();
  }

  private follow({ chats }: ChatConnection, { current }: ChatList): void {
    // A chat the list does not tell of yet has no name to show, and it is not a new one.
    this.titled = current !== undefined;
    this.name =
      current === undefined ? this.texts.say("chat.new") : (chats.find(current)?.title ?? "");
    this.draw();
  }

  private draw(): void {
    const { heading } = this;
    const name = this.pairing ? "" : this.name;
    heading.hidden = this.pairing;
    heading.lang = this.titled ? "" : this.texts.language;
    if (heading.textContent === name) return;
    // The title is the owner's text, shown as text only (UI-11); the tooltip has what one line cuts off.
    heading.textContent = name;
    heading.title = name;
  }
}
