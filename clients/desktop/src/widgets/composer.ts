import type { Conversation } from "@crawdad/shared";
import { declinedElements, questionElements } from "./trust-question";
import type { ButtonGuard } from "./guard";
import { iconButton } from "./icons";
import { MoreBelow } from "./more-below";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/**
 * `composer`: the text field, Send and Stop (`UI-2`, `UI-15`, `UI-18`); while the folder is not trusted, the
 * question about it above the field (`UI-34`), which is disabled and keeps its text.
 */
export class ComposerWidget extends Widget {
  private readonly form = this.ownerDocument.createElement("form");
  private readonly input = this.ownerDocument.createElement("textarea");
  private readonly send = this.ownerDocument.createElement("button");
  private readonly stop = this.ownerDocument.createElement("button");

  private readonly question = this.ownerDocument.createElement("section");
  private readonly scrolled = new MoreBelow(this.question);
  private connection: ChatConnection | undefined;
  private guard: ButtonGuard | undefined;
  /** The owner does not trust the folder; the question is folded until they ask for it (`UI-36`). */
  private declined = false;
  private drawn = "";
  /** Counts the drawings of the question: what it asks has changed each time. */
  private drawings = 0;
  /** The visit to a chat that the text in the field was typed in. */
  private visit: number | undefined;
  /** The last text that came back and is in the field again. */
  private returned = 0;

  protected build({ connection, guard }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    this.question.dataset["role"] = "trust";
    this.question.setAttribute("aria-label", "Trust in the folder");
    const { form, input, send, stop } = this;
    form.dataset["role"] = "chat";
    // UI-18: several lines; autocomplete off keeps the browser from restoring the text after a reload.
    input.name = "text";
    input.autocomplete = "off";
    input.setAttribute("aria-label", "Message");
    send.type = "submit";
    iconButton(send, "send", "Send");
    guard.hold(send, "send");
    // UI-15: in the place of Send while an answer is under way and the agent can stop it.
    stop.type = "button";
    stop.dataset["role"] = "stop";
    iconButton(stop, "stop", "Stop");
    guard.hold(stop, "stop");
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

    this.append(this.question, form);
  }

  protected override show(conversation: Conversation): void {
    this.input.disabled = !conversation.canSend;
    this.send.disabled = !conversation.canSend;
    this.stop.hidden = !conversation.canStop;
    this.form.hidden = PAIRING_STATES.has(conversation.state);
    // Stop is there without the trust too: an answer under way goes on.
    this.send.hidden = conversation.canStop;
    this.input.placeholder = whyDisabled(conversation);
    // UI-18: New chat and choosing another chat leave the field empty.
    if (this.visit !== undefined && this.visit !== conversation.visit) this.input.value = "";
    this.visit = conversation.visit;
    const { returned } = conversation;
    if (returned && returned.id !== this.returned) {
      this.returned = returned.id;
      // What was typed meanwhile stays, after the text that was sent first.
      this.input.value = [returned.text, this.input.value].filter((text) => text !== "").join("\n");
    }
    this.showQuestion(conversation);
  }

  /** Draws the question only when it has changed, so the parts of an answer do not take the focus from it. */
  private showQuestion({ trust, state }: Conversation): void {
    this.question.hidden = trust === undefined || PAIRING_STATES.has(state);
    if (trust === undefined) this.declined = false;
    const drawing = JSON.stringify([trust, this.declined]);
    if (drawing === this.drawn) return;
    this.drawn = drawing;
    const key = `trust ${++this.drawings}`;
    const doc = this.ownerDocument;
    if (trust === undefined) {
      this.scrolled.fill([]);
    } else if (this.declined) {
      this.scrolled.fill(declinedElements(doc, () => this.decline(false)));
    } else {
      this.scrolled.fill(
        questionElements(doc, trust, {
          trust: () => this.connection?.giveTrust(),
          decline: () => this.decline(true),
          askAgain: () => this.connection?.askAgain(),
          hold: (trust) => this.guard?.hold(trust, key),
        }),
      );
    }
  }

  private decline(declined: boolean): void {
    this.declined = declined;
    if (this.connection) this.showQuestion(this.connection.conversation);
  }
}

/** What the empty field says while it takes no text (`UI-42`). */
function whyDisabled({ canSend, canStop, entries, state, trust }: Conversation): string {
  if (canSend) return "";
  if (trust !== undefined) return "Answer the question above first";
  const last = entries.at(-1);
  const answering = last?.kind === "user" || (last?.kind === "agent" && !last.complete);
  return state === "connected" && (canStop || answering) ? "The agent is answering…" : "";
}
