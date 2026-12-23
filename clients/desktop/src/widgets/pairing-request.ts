import type { Conversation, PairingNoticeView, PairingRequestView } from "@crawdad/shared";
import { detailsPieces } from "../details";
import { nameNodes, phraseNodes, pieceNodes } from "./marks";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/** How long a closed request stays to say how it ended (`UI-53`). */
const CLOSED_SHOWN_MS = 5000;

/**
 * `pairing-request`: the request to confirm a new device (`UI-52`, `UI-53`) and the notice that one was paired
 * (`UI-54`), whichever chat is shown. What the new device sent is text, with escaped characters marked; the
 * address the service saw is on a line of its own.
 */
export class PairingRequestWidget extends Widget {
  private readonly section = this.ownerDocument.createElement("section");
  private readonly name = this.line("pairing-request-name");
  private readonly agent = this.line("pairing-request-agent");
  private readonly address = this.line("pairing-request-address");
  private readonly check = this.ownerDocument.createElement("strong");
  private readonly timeLeft = this.ownerDocument.createElement("span");
  private readonly confirm = this.ownerDocument.createElement("button");
  private readonly decline = this.ownerDocument.createElement("button");
  private readonly outcome = this.line("pairing-request-outcome");
  private readonly notice = this.ownerDocument.createElement("p");
  private readonly noticeText = this.ownerDocument.createElement("span");
  private connection: ChatConnection | undefined;
  /** The request shown and the interval that counts its time down. */
  private shown: PairingRequestView | undefined;
  private ticking: ReturnType<typeof setInterval> | undefined;
  private hiding: ReturnType<typeof setTimeout> | undefined;
  private noticeId = 0;
  private dismissedNotice = 0;

  protected build({ connection }: WidgetContext): void {
    this.connection = connection;
    const doc = this.ownerDocument;
    const { texts } = this;
    const section = this.section;
    section.dataset["role"] = "pairing-request";
    section.hidden = true;

    const title = doc.createElement("p");
    title.dataset["role"] = "pairing-request-title";
    title.textContent = texts.say("pairing.request.title");
    this.check.dataset["role"] = "pairing-request-check";
    const checkLine = this.line("pairing-request-check-line");
    checkLine.append(
      ...phraseNodes(doc, texts.compose("pairing.request.check", { check: [this.check] })),
    );
    const advice = doc.createElement("p");
    advice.textContent = texts.say("pairing.request.advice");
    this.timeLeft.dataset["role"] = "pairing-time-left";
    const timeLine = doc.createElement("p");
    timeLine.append(
      ...phraseNodes(doc, texts.compose("pairing.request.time_left", { time: [this.timeLeft] })),
    );

    const buttons = doc.createElement("p");
    buttons.dataset["role"] = "pairing-request-buttons";
    this.confirm.type = "button";
    this.confirm.textContent = texts.say("pairing.request.confirm");
    this.confirm.dataset["role"] = "pairing-confirm";
    this.confirm.addEventListener("click", () => this.answer(true));
    this.decline.type = "button";
    this.decline.textContent = texts.say("pairing.request.decline");
    this.decline.dataset["role"] = "pairing-decline";
    this.decline.addEventListener("click", () => this.answer(false));
    buttons.append(this.confirm, this.decline);

    section.append(
      title,
      this.name,
      this.agent,
      this.address,
      checkLine,
      advice,
      timeLine,
      buttons,
      this.outcome,
    );

    this.notice.dataset["role"] = "pairing-notice";
    this.notice.hidden = true;
    const dismiss = doc.createElement("button");
    dismiss.type = "button";
    dismiss.textContent = texts.say("pairing.notice.dismiss");
    dismiss.addEventListener("click", () => {
      this.dismissedNotice = this.noticeId;
      this.notice.hidden = true;
    });
    this.notice.append(this.noticeText, " ", dismiss);

    this.append(section, this.notice);
  }

  protected override show(conversation: Conversation): void {
    const pairingScreen = PAIRING_STATES.has(conversation.state);
    this.showRequest(pairingScreen ? undefined : conversation.pairingRequest);
    this.showNotice(pairingScreen ? undefined : conversation.pairingNotice);
  }

  private showRequest(request: PairingRequestView | undefined): void {
    const before = this.shown;
    this.shown = request;
    if (!request) {
      this.stopTicking();
      this.section.hidden = true;
      return;
    }
    if (before?.requestId !== request.requestId) {
      clearTimeout(this.hiding);
      this.hiding = undefined;
      this.fill(request);
      this.section.hidden = false;
    }
    const open = request.state === "open";
    this.confirm.disabled = !open || this.left() <= 0;
    this.decline.disabled = this.confirm.disabled;
    if (open) {
      this.tick();
      this.ticking ??= setInterval(() => this.tick(), 1000);
    } else {
      this.stopTicking();
    }
    if (request.state === "closed" && request.outcome !== undefined) {
      this.outcome.replaceChildren(...this.outcomeNodes(request.outcome, request.device));
      if (before?.state !== "closed" || before.requestId !== request.requestId) {
        this.hiding = setTimeout(() => {
          this.section.hidden = true;
        }, CLOSED_SHOWN_MS);
      }
    }
  }

  private fill(request: PairingRequestView): void {
    const doc = this.ownerDocument;
    this.name.replaceChildren(...pieceNodes(doc, this.texts, detailsPieces(request.name)));
    this.agent.replaceChildren(
      ...(request.userAgent === null
        ? [this.texts.say("pairing.request.no_browser")]
        : pieceNodes(doc, this.texts, detailsPieces(request.userAgent))),
    );
    this.address.textContent = this.texts.say("pairing.request.address", {
      address: request.address,
    });
    this.check.textContent = request.check;
    this.outcome.textContent = "";
  }

  /** How the request ended (`UI-53`); the name of the device that answered is text with its marks. */
  private outcomeNodes(
    outcome: NonNullable<PairingRequestView["outcome"]>,
    device: string | undefined,
  ): (Node | string)[] {
    const { ownerDocument: doc, texts } = this;
    if (outcome !== "confirmed" && outcome !== "declined") {
      return [texts.say(`pairing.outcome.${outcome}`)];
    }
    if (device === undefined) return [texts.say(`pairing.outcome.${outcome}_unnamed`)];
    return phraseNodes(
      doc,
      texts.compose(`pairing.outcome.${outcome}`, { device: nameNodes(doc, texts, device) }),
    );
  }

  private showNotice(notice: PairingNoticeView | undefined): void {
    if (!notice || notice.id === this.noticeId) {
      this.notice.hidden = notice === undefined || this.dismissedNotice === notice.id;
      return;
    }
    this.noticeId = notice.id;
    const at = this.texts.time(new Date(notice.at));
    this.noticeText.replaceChildren(
      ...phraseNodes(
        this.ownerDocument,
        this.texts.compose("pairing.notice", {
          device: pieceNodes(this.ownerDocument, this.texts, detailsPieces(notice.name)),
          address: notice.address,
          time: at,
        }),
      ),
    );
    this.notice.hidden = false;
  }

  private answer(confirm: boolean): void {
    const request = this.shown;
    if (!request || this.confirm.disabled) return;
    if (this.connection?.answerPairing(request.requestId, confirm)) {
      this.confirm.disabled = true;
      this.decline.disabled = true;
    }
  }

  /** Seconds left, never below zero. */
  private left(): number {
    return this.shown ? Math.max(0, Math.ceil((this.shown.endsAt - Date.now()) / 1000)) : 0;
  }

  private tick(): void {
    const left = this.left();
    this.timeLeft.textContent = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")}`;
    if (left <= 0) {
      this.confirm.disabled = true;
      this.decline.disabled = true;
      this.stopTicking();
    }
  }

  private stopTicking(): void {
    clearInterval(this.ticking);
    this.ticking = undefined;
  }

  private line(role: string): HTMLParagraphElement {
    const line = this.ownerDocument.createElement("p");
    line.dataset["role"] = role;
    return line;
  }
}
