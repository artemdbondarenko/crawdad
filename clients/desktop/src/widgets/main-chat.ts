import { chatTitle, type SessionSummary, type Texts } from "@crawdad/shared";

/** The title of the main chat of a subchat as a button that shows that chat (`UI-40`, `UI-67`). */
export class MainChatButton {
  readonly element: HTMLButtonElement;
  private main: SessionSummary | undefined;

  constructor(
    doc: Document,
    private readonly texts: Texts,
    openChat: (sessionId: string) => boolean,
  ) {
    this.element = doc.createElement("button");
    this.element.type = "button";
    this.element.dataset["role"] = "main-chat";
    this.element.addEventListener("click", () => {
      if (this.main) openChat(this.main.session_id);
    });
  }

  /** Without a connection no chat can be opened, as in the list. */
  show(main: SessionSummary, connected: boolean): void {
    this.main = main;
    this.element.disabled = !connected;
    // The title is the owner's text, shown as text only (UI-11); the tooltip has what the page cuts off.
    const { words, lang } = chatTitle(this.texts, main.title);
    if (this.element.textContent !== words) this.element.textContent = words;
    this.element.title = words;
    this.element.lang = lang;
  }
}
