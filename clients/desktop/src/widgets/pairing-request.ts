import type { Conversation, PairingNoticeView, PairingRequestView } from "@crawdad/shared";
import { detailsPieces } from "../details";
import { pieceNodes } from "./marks";
import { PAIRING_STATES, Widget, type ChatConnection, type WidgetContext } from "./widget";

/** How long a closed request stays to say how it ended (`UI-53`). */
const CLOSED_SHOWN_MS = 5000;

const OUTCOMES: Record<NonNullable<PairingRequestView["outcome"]>, (device: string) => string> = {
  confirmed: (device) => `Confirmed on ${device}`,
  declined: (device) => `Declined on ${device}`,
  expired: () => "Time ran out",
  left: () => "The new device left",
  no_confirmer: () => "No paired device is left to confirm",
  failed: () => "Pairing failed",
  refused: () => "The request is closed already",
};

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
    const section = this.section;
    section.dataset["role"] = "pairing-request";
    section.hidden = true;

    const title = doc.createElement("p");
    title.dataset["role"] = "pairing-request-title";
    title.textContent = "A new device asks to be paired";
    this.check.dataset["role"] = "pairing-request-check";
    const checkLine = this.line("pairing-request-check-line");
    checkLine.append("Check value: ", this.check);
    const advice = doc.createElement("p");
    advice.textContent =
      "Confirm only if the device in your hands shows the same check value and you started the pairing.";
    this.timeLeft.dataset["role"] = "pairing-time-left";
    const timeLine = doc.createElement("p");
    timeLine.append("Time left: ", this.timeLeft);

    const buttons = doc.createElement("p");
    buttons.dataset["role"] = "pairing-request-buttons";
    this.confirm.type = "button";
    this.confirm.textContent = "Confirm";
    this.confirm.dataset["role"] = "pairing-confirm";
    this.confirm.addEventListener("click", () => this.answer(true));
    this.decline.type = "button";
    this.decline.textContent = "Decline";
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
    dismiss.textContent = "OK";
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
      this.outcome.textContent = OUTCOMES[request.outcome](request.device ?? "a paired device");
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
        ? ["No browser named"]
        : pieceNodes(doc, this.texts, detailsPieces(request.userAgent))),
    );
    this.address.replaceChildren(`From the address ${request.address}`);
    this.check.textContent = request.check;
    this.outcome.textContent = "";
  }

  private showNotice(notice: PairingNoticeView | undefined): void {
    if (!notice || notice.id === this.noticeId) {
      this.notice.hidden = notice === undefined || this.dismissedNotice === notice.id;
      return;
    }
    this.noticeId = notice.id;
    const at = this.texts.time(new Date(notice.at));
    this.noticeText.replaceChildren(
      "Paired ",
      ...pieceNodes(this.ownerDocument, this.texts, detailsPieces(notice.name)),
      ` from ${notice.address} at ${at}`,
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
