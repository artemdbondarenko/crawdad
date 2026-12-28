import type { Conversation, Texts } from "@crawdad/shared";
import { DictatedText } from "../voice/dictated-text";
import type { Dictation, DictationEnd, DictationState } from "../voice/dictation";
import { VoiceLine } from "../voice/voice-line";
import { DraftPictures, pastedFiles } from "./draft-pictures";
import { declinedElements, questionElements } from "./trust-question";
import type { ButtonGuard } from "./guard";
import { iconButton } from "./icons";
import { MoreBelow } from "./more-below";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/**
 * `composer`: the text field, Send and Stop (`UI-2`, `UI-15`, `UI-18`), the microphone button and the line about the
 * dictation (`VOICE-1`, `VOICE-7`), the pasted pictures above the text in the same frame (`PIC-4`); while the folder is not trusted, the
 * question about it above the field (`UI-34`), which is disabled and keeps its text.
 */
export class ComposerWidget extends Widget {
  private readonly form = this.ownerDocument.createElement("form");
  private readonly input = this.ownerDocument.createElement("textarea");
  private readonly send = this.ownerDocument.createElement("button");
  private readonly stop = this.ownerDocument.createElement("button");
  private readonly voice = this.ownerDocument.createElement("button");
  private readonly dictated = new DictatedText(this.input, () => this.marksChanged());
  private line: VoiceLine | undefined;
  private pictures: DraftPictures | undefined;
  private dictation: Dictation | undefined;
  /** How the last dictation ended, while the line says it, and the visit it ended in. */
  private end: { readonly how: DictationEnd; readonly visit: number } | undefined;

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

  protected build({ connection, dictation, guard, pictures: tools }: WidgetContext): void {
    this.connection = connection;
    this.guard = guard;
    this.dictation = dictation;
    this.question.dataset["role"] = "trust";
    this.question.setAttribute("aria-label", this.texts.say("trust.label"));
    const { form, input, send, stop, voice, dictated } = this;
    form.dataset["role"] = "chat";
    // UI-18: several lines; autocomplete off keeps the browser from restoring the text after a reload.
    input.name = "text";
    input.autocomplete = "off";
    input.setAttribute("aria-label", this.texts.say("composer.message"));
    send.type = "submit";
    iconButton(send, "send", this.texts.say("composer.send"));
    guard.hold(send, "send");
    // UI-15: in the place of Send while an answer is under way and the agent can stop it.
    stop.type = "button";
    stop.dataset["role"] = "stop";
    iconButton(stop, "stop", this.texts.say("composer.stop"));
    guard.hold(stop, "stop");
    stop.addEventListener("click", () => connection.stop());
    voice.type = "button";
    voice.dataset["role"] = "voice";
    guard.hold(voice, "voice");
    voice.addEventListener("click", () => {
      // One button for all; while the browser is asked or the speech is recognized it does nothing.
      const { phase } = dictation.state;
      if (phase === "off") void dictation.start();
      else if (phase === "waiting") dictation.cancel();
      else void dictation.finish();
    });
    const line = new VoiceLine(this.ownerDocument, this.texts, guard, () => dictation.cancel());
    this.line = line;
    this.showButton(dictation.state);
    dictation.subscribe((state) => this.follow(state));
    dictation.onLevel((level) => line.hear(level));
    form.append(dictated.layer, input, voice, send, stop);

    form.addEventListener("submit", (event) => {
      event.preventDefault();
      this.submit(input.value.trim());
    });
    input.addEventListener("input", () => this.forget());

    const pictures = new DraftPictures(
      this.ownerDocument,
      this.texts,
      tools,
      () => this.allow(connection.conversation),
      input,
    );
    this.pictures = pictures;
    // A field that takes no text gets no paste either (PIC-1).
    input.addEventListener("paste", (event) => {
      const files = pastedFiles(event.clipboardData);
      if (!files) return;
      event.preventDefault();
      pictures.add(files);
    });

    // UI-18: a plain Enter stays a line break; Ctrl+Enter or Cmd+Enter sends, not while composing.
    input.addEventListener("keydown", (event) => {
      if (event.key !== "Enter" || !(event.ctrlKey || event.metaKey)) return;
      if (event.isComposing || input.disabled) return;
      event.preventDefault();
      form.requestSubmit();
    });

    form.prepend(pictures.element);
    // The free place beside the pictures belongs to the field too.
    pictures.element.addEventListener("click", ({ target }) => {
      if (!(target as Element).closest("button, dialog, p")) input.focus({ preventScroll: true });
    });

    this.append(this.question, line.element, form);
  }

  private submit(text: string): void {
    const { connection, dictation, pictures, visit } = this;
    // VOICE-11: nothing is sent during a dictation.
    if (!connection || !pictures || dictation?.state.phase !== "off" || pictures.preparing) return;
    if (pictures.pictures.length === 0) {
      if (text !== "" && connection.send(text)) this.empty();
      return;
    }
    // The text and the pictures stay in the field until the message is sent (PIC-8).
    void connection.sendWithPictures(text, pictures.pictures).then((sent) => {
      if (sent && this.visit === visit) this.empty();
    });
  }

  protected override show(conversation: Conversation): void {
    this.input.disabled = !conversation.canSend;
    this.stop.hidden = !conversation.canStop;
    this.form.hidden = PAIRING_STATES.has(conversation.state);
    // Stop is there without the trust too: an answer under way goes on.
    this.send.hidden = conversation.canStop;
    this.input.placeholder = whyDisabled(this.texts, conversation);
    // UI-18: New chat and choosing another chat leave the field empty.
    if (this.visit !== undefined && this.visit !== conversation.visit) {
      // UI-65: a chat that is deleted takes nothing of the owner's with it.
      if (!conversation.afterDeleted) {
        this.input.value = "";
        this.dictated.clear();
        this.pictures?.clear();
      }
      // That the recording was deleted because of this visit is still to be read.
      if (this.end?.visit !== conversation.visit) this.forget();
    }
    this.visit = conversation.visit;
    const { returned } = conversation;
    if (returned && returned.id !== this.returned) {
      this.returned = returned.id;
      // What was typed meanwhile stays, after the text that was sent first.
      if (returned.text !== "") this.dictated.prepend(returned.text);
      if (returned.pictures) this.pictures?.putBack(returned.pictures);
    }
    this.pictures?.setSending(conversation.sendingPictures === true);
    this.allow(conversation);
    this.showLine();
    this.showQuestion(conversation);
  }

  /** Which of the buttons in the field can be pressed; the one that ends a recording always can (`VOICE-3`). */
  private allow({ canSend }: Conversation): void {
    const off = this.dictation?.state.phase === "off";
    this.send.disabled = !canSend || !off || this.pictures?.preparing === true;
    this.voice.disabled = !canSend && off;
  }

  private follow(state: DictationState): void {
    const { connection, input } = this;
    if (!connection) return;
    if (this.voice.dataset["voiceState"] !== state.phase) this.showButton(state);
    this.end = undefined;
    if (state.phase === "off") {
      // The button that was pressed is another one now or gone, so the owner goes on in the field.
      const { activeElement } = this.ownerDocument;
      if (activeElement === this.voice || this.line?.element.contains(activeElement)) {
        input.focus({ preventScroll: true });
      }
      if (state.end) this.end = { how: state.end, visit: connection.conversation.visit };
      if (state.end?.kind === "text") this.dictated.insert(state.end.text);
    }
    this.allow(connection.conversation);
    this.showLine();
  }

  private showButton({ phase }: DictationState): void {
    const { voice } = this;
    voice.dataset["voiceState"] = phase;
    iconButton(voice, "microphone", this.texts.say(NAMES[phase] ?? "voice.button.dictate"));
    // Not disabled, which would take the focus from it.
    const idle = phase === "starting" || phase === "recognizing";
    voice.setAttribute("aria-disabled", String(idle));
    // Another action in the same place (UI-39).
    this.guard?.renew("voice");
  }

  private showLine(): void {
    if (!this.line || !this.dictation || !this.connection) return;
    this.line.show(this.dictation.state, this.end?.how);
    if (PAIRING_STATES.has(this.connection.conversation.state)) this.line.element.hidden = true;
    this.guard?.changed();
  }

  /** The line no longer asks to check a text that the owner has changed or sent. */
  private marksChanged(): void {
    if (this.dictated.marked || this.end?.how.kind !== "text") return;
    this.end = undefined;
    this.showLine();
  }

  /** The owner goes on: how the last dictation ended does not matter any more. */
  private forget(): void {
    if (!this.end) return;
    this.end = undefined;
    this.showLine();
  }

  private empty(): void {
    this.input.value = "";
    this.dictated.clear();
    this.pictures?.clear();
    this.forget();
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
      this.scrolled.fill([], this.texts.say("more-below"));
    } else if (this.declined) {
      this.scrolled.fill(
        declinedElements(doc, this.texts, () => this.decline(false)),
        this.texts.say("more-below"),
      );
    } else {
      this.scrolled.fill(
        questionElements(doc, this.texts, trust, {
          trust: () => this.connection?.giveTrust(),
          decline: () => this.decline(true),
          askAgain: () => this.connection?.askAgain(),
          hold: (trust) => this.guard?.hold(trust, key),
        }),
        this.texts.say("more-below"),
      );
    }
  }

  private decline(declined: boolean): void {
    this.declined = declined;
    if (this.connection) this.showQuestion(this.connection.conversation);
  }
}

/** What the microphone button does while the microphone is on. */
const NAMES = {
  off: undefined,
  starting: undefined,
  waiting: "voice.button.turn_off",
  recording: "voice.button.finish",
  recognizing: undefined,
} as const satisfies Record<DictationState["phase"], string | undefined>;

/** What the empty field says while it takes no text (`UI-42`). */
function whyDisabled(
  texts: Texts,
  { canSend, canStop, entries, sendingPictures, state, trust }: Conversation,
): string {
  if (canSend || sendingPictures) return "";
  if (trust !== undefined) return texts.say("composer.answer_question");
  const last = entries.at(-1);
  const answering = last?.kind === "user" || (last?.kind === "agent" && !last.complete);
  return state === "connected" && (canStop || answering) ? texts.say("composer.answering") : "";
}
