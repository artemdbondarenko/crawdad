import { chatTitle, type SessionSummary, type Texts } from "@crawdad/shared";
import type { ButtonGuard } from "./guard";
import { mark, phraseNodes } from "./marks";

/** What the question needs from the list. */
export interface DeleteQuestionParts {
  readonly texts: Texts;
  readonly guard: ButtonGuard;
  /** The owner has confirmed. */
  readonly confirm: () => void;
  /** Called once, however the question is closed. */
  readonly closed: () => void;
}

/**
 * The question before a chat is deleted (`UI-63`), in a window over the page. It is about the chat as it is when it is
 * asked. `changed` says that it is asked again, because the chat went on since the first time.
 */
export class DeleteQuestion {
  readonly element: HTMLDialogElement;

  constructor(
    doc: Document,
    chat: SessionSummary,
    changed: boolean,
    { texts, guard, confirm, closed }: DeleteQuestionParts,
  ) {
    const dialog = doc.createElement("dialog");
    this.element = dialog;
    dialog.dataset["role"] = "chat-delete";
    const { words, lang } = chatTitle(texts, chat.title);
    dialog.setAttribute("aria-label", texts.say("chats.delete.question", { title: words }));
    // The title is the owner's text, shown as text only (UI-11).
    const title = mark(doc, "chat-title", words);
    title.lang = lang;
    const question = doc.createElement("p");
    question.dataset["role"] = "chat-delete-question";
    question.append(
      ...phraseNodes(doc, texts.compose("chats.delete.question", { title: [title] })),
    );
    const lines = [
      ...(changed ? [texts.say("error.chat_changed")] : []),
      texts.say("chats.delete.for_good"),
      ...(isBusy(chat) ? [texts.say("chats.delete.busy")] : []),
      texts.say("chats.delete.agent"),
    ].map((words) => {
      const line = doc.createElement("p");
      line.textContent = words;
      return line;
    });

    const cancel = doc.createElement("button");
    cancel.type = "button";
    cancel.dataset["role"] = "chat-delete-no";
    cancel.textContent = texts.say("chats.delete.cancel");
    // The window gives the focus to a button by itself, and this one allows nothing (UI-39).
    cancel.autofocus = true;
    cancel.addEventListener("click", () => dialog.close());
    const yes = doc.createElement("button");
    yes.type = "button";
    yes.dataset["role"] = "chat-delete-yes";
    yes.textContent = texts.say("chats.delete.yes");
    guard.hold(yes, "chat-delete");
    // Every question is a new one.
    guard.renew("chat-delete");
    yes.addEventListener("click", () => {
      dialog.close();
      confirm();
    });
    const buttons = doc.createElement("div");
    buttons.dataset["role"] = "chat-delete-buttons";
    buttons.append(cancel, yes);
    dialog.append(question, ...lines, buttons);
    // Esc closes it too.
    dialog.addEventListener("close", () => {
      dialog.remove();
      closed();
    });
  }

  /** Shows the question in `parent`. */
  open(parent: HTMLElement): void {
    parent.append(this.element);
    this.element.showModal();
  }

  close(): void {
    this.element.close();
  }
}

/** The chat has an answer under way or a request open. */
export function isBusy({ state }: SessionSummary): boolean {
  return state === "answering" || state === "waiting";
}
